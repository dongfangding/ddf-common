package com.ddf.common.captcha.storage;

import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.commons.lang3.StringUtils;

/**
 * 轻量级本地内存 {@link CaptchaStorage} 实现，支持按条目 TTL 过期、有界容量淘汰与惰性/定期清理，
 * 适用于单机或无 Redis 依赖场景（{@code customizer.infra.captcha.cache-type=local}）。
 *
 * @author snowball
 * @version 1.0
 */
public class LocalCaptchaStorage implements CaptchaStorage {

    /**
     * 本地验证码缓存默认最大条目数上限（防内存无限增长）
     */
    public static final int DEFAULT_MAX_SIZE = 10_000;
    private static final int CLEANUP_INTERVAL = 64;

    private final ConcurrentHashMap<String, CacheEntry> store = new ConcurrentHashMap<>();
    private final AtomicInteger writeCount = new AtomicInteger(0);
    private final AtomicLong sequence = new AtomicLong(0);
    private final Object evictLock = new Object();
    private final Clock clock;
    private final int maxSize;

    /**
     * 使用系统 UTC 时钟与默认容量上限 {@link #DEFAULT_MAX_SIZE} 构造本地验证码存储。
     */
    public LocalCaptchaStorage() {
        this(Clock.systemUTC(), DEFAULT_MAX_SIZE);
    }

    /**
     * 使用指定时钟与默认容量上限构造本地验证码存储（便于单元测试控制过期时间）。
     *
     * @param clock 时钟实例
     */
    public LocalCaptchaStorage(Clock clock) {
        this(clock, DEFAULT_MAX_SIZE);
    }

    /**
     * 使用系统 UTC 时钟与指定容量上限构造本地验证码存储。
     *
     * @param maxSize 最大缓存条目数，必须大于 0
     */
    public LocalCaptchaStorage(int maxSize) {
        this(Clock.systemUTC(), maxSize);
    }

    /**
     * 使用指定时钟与容量上限构造本地验证码存储。
     *
     * @param clock 时钟实例
     * @param maxSize 最大缓存条目数，必须大于 0
     */
    public LocalCaptchaStorage(Clock clock, int maxSize) {
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maxSize <= 0) {
            throw new IllegalArgumentException("maxSize 必须大于 0: " + maxSize);
        }
        this.maxSize = maxSize;
    }

    @Override
    public void putAnswer(String tokenKey, String answer, long expireSeconds) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey)) {
            throw new IllegalArgumentException("非法的验证码 Key: " + tokenKey);
        }
        String normalizedAnswer = answer == null ? "" : answer.toLowerCase(Locale.ROOT);
        putEntry(tokenKey, normalizedAnswer, expireSeconds);
    }

    @Override
    public String getAnswer(String tokenKey) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey)) {
            return null;
        }
        return getValidValue(tokenKey);
    }

    @Override
    public void deleteAnswer(String tokenKey) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey)) {
            return;
        }
        store.remove(tokenKey);
    }

    @Override
    public boolean consumeAnswer(String tokenKey, String expectedCode) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey) || StringUtils.isBlank(expectedCode)) {
            return false;
        }
        CacheEntry entry = store.remove(tokenKey);
        if (entry == null || entry.isExpired(clock.millis())) {
            return false;
        }
        return entry.value().equalsIgnoreCase(expectedCode);
    }

    @Override
    public void putVerification(String uuid, String verification, long expireSeconds) {
        if (StringUtils.isAnyBlank(uuid, verification)) {
            throw new IllegalArgumentException("验证码 uuid 与 verification 均不能为空");
        }
        putEntry(verificationKey(uuid), verification, expireSeconds);
    }

    @Override
    public boolean consumeVerification(String uuid, String verification) {
        if (StringUtils.isAnyBlank(uuid, verification)) {
            return false;
        }
        return consumeVerificationAtomically(verificationKey(uuid), verification);
    }

    /**
     * 清理所有已过期条目。
     */
    public void purgeExpired() {
        long now = clock.millis();
        store.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
    }

    int size() {
        return store.size();
    }

    private void putEntry(String key, String value, long expireSeconds) {
        long now = clock.millis();
        if (expireSeconds <= 0) {
            store.remove(key);
            return;
        }
        long ttlMillis = expireSeconds > Long.MAX_VALUE / 1000L ? Long.MAX_VALUE - now : expireSeconds * 1000L;
        long expireAtMillis = (Long.MAX_VALUE - now < ttlMillis) ? Long.MAX_VALUE : now + ttlMillis;
        if (!store.containsKey(key) && store.size() >= maxSize) {
            synchronized (evictLock) {
                if (!store.containsKey(key) && store.size() >= maxSize) {
                    purgeExpired();
                    while (store.size() >= maxSize) {
                        if (!evictOldest()) {
                            break;
                        }
                    }
                }
                store.put(key, new CacheEntry(value, expireAtMillis, sequence.incrementAndGet()));
            }
        } else {
            store.put(key, new CacheEntry(value, expireAtMillis, sequence.incrementAndGet()));
        }
        if ((writeCount.incrementAndGet() & (CLEANUP_INTERVAL - 1)) == 0) {
            purgeExpired();
        }
    }

    private boolean evictOldest() {
        String oldestKey = null;
        long oldestOrder = Long.MAX_VALUE;
        for (Map.Entry<String, CacheEntry> entry : store.entrySet()) {
            long order = entry.getValue().createdOrder();
            if (order < oldestOrder) {
                oldestOrder = order;
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey == null) {
            return false;
        }
        store.remove(oldestKey);
        return true;
    }

    private String getValidValue(String key) {
        long now = clock.millis();
        CacheEntry entry = store.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.isExpired(now)) {
            store.remove(key, entry);
            return null;
        }
        return entry.value();
    }

    private boolean consumeVerificationAtomically(String key, String expectedValue) {
        long now = clock.millis();
        AtomicBoolean matched = new AtomicBoolean(false);
        store.compute(key, (k, existing) -> {
            if (existing == null || existing.isExpired(now)) {
                return null;
            }
            if (Objects.equals(existing.value(), expectedValue)) {
                matched.set(true);
                return null;
            }
            return existing;
        });
        return matched.get();
    }

    private String verificationKey(String uuid) {
        return CaptchaStorage.buildVerificationKey(uuid);
    }

    private record CacheEntry(String value, long expireAtMillis, long createdOrder) {
        boolean isExpired(long nowMillis) {
            return nowMillis >= expireAtMillis;
        }
    }
}
