package com.ddf.common.captcha.storage;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link LocalCaptchaStorage} 本地内存存储、过期清理与原子核销测试。
 */
class LocalCaptchaStorageTest {

    @Test
    void shouldSupportAnswerLifecycleCaseInsensitiveConsumeAndExpiration() {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        LocalCaptchaStorage storage = new LocalCaptchaStorage(mutableClock(now));

        String key = storage.buildTokenKey("local-1");
        storage.putAnswer(key, "Ab3D", 10);
        assertThat(storage.getAnswer(key)).isEqualTo("ab3d");

        // 首次输入错误答案立即原子删除，防止暴力穷举（后续输入正确答案也必须失败）
        assertThat(storage.consumeAnswer(key, "wrong")).isFalse();
        assertThat(storage.getAnswer(key)).isNull();
        assertThat(storage.consumeAnswer(key, "AB3d")).isFalse();

        // 重新写入后，正确验证码忽略大小写原子核销且防重放
        storage.putAnswer(key, "Ab3D", 10);
        assertThat(storage.consumeAnswer(key, "AB3d")).isTrue();
        assertThat(storage.consumeAnswer(key, "ab3d")).isFalse();
        assertThat(storage.getAnswer(key)).isNull();

        // 过期后读取与核销均失效并惰性清理
        String expiringKey = storage.buildTokenKey("local-2");
        storage.putAnswer(expiringKey, "9999", 5);
        now.addAndGet(5_000L);
        assertThat(storage.getAnswer(expiringKey)).isNull();
        assertThat(storage.consumeAnswer(expiringKey, "9999")).isFalse();
        assertThat(storage.size()).isZero();
    }

    @Test
    void shouldValidateKeysAndVerificationAndPurgeExpiredEntries() {
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        LocalCaptchaStorage storage = new LocalCaptchaStorage(mutableClock(now));

        assertThatThrownBy(() -> storage.putAnswer("user:1", "abcd", 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.putAnswer("RUNNING:CAPTCHA:1:verification", "abcd", 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(storage.getAnswer("user:1")).isNull();
        assertThat(storage.consumeAnswer("user:1", "abcd")).isFalse();

        assertThatThrownBy(() -> storage.putVerification(" ", "v1", 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.putVerification("u1", null, 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(storage.consumeVerification("", "v1")).isFalse();
        assertThat(storage.consumeVerification("u1", "  ")).isFalse();

        storage.putVerification("u1", "token-v1", 10);
        assertThat(storage.consumeVerification("u1", "wrong")).isFalse();
        assertThat(storage.consumeVerification("u1", "token-v1")).isTrue();
        assertThat(storage.consumeVerification("u1", "token-v1")).isFalse();

        // 已带 RUNNING:CAPTCHA: 前缀的 uuid 不得重复拼接双前缀
        String prefixedUuid = storage.buildTokenKey("u2");
        storage.putVerification(prefixedUuid, "token-v2", 10);
        assertThat(storage.consumeVerification("u2", "token-v2")).isTrue();
        assertThat(storage.consumeVerification(prefixedUuid, "token-v2")).isFalse();

        // 批量过期后主动清理
        storage.putAnswer(storage.buildTokenKey("e1"), "a1", 3);
        storage.putVerification("e2", "v2", 3);
        storage.putAnswer(storage.buildTokenKey("keep"), "a3", 30);
        now.addAndGet(5_000L);
        storage.purgeExpired();
        assertThat(storage.size()).isEqualTo(1);
        assertThat(storage.getAnswer(storage.buildTokenKey("keep"))).isEqualTo("a3");
    }

    @Test
    void shouldBoundMaxSizeByPurgingExpiredFirstThenEvictingOldest() {
        assertThatThrownBy(() -> new LocalCaptchaStorage(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LocalCaptchaStorage(-5)).isInstanceOf(IllegalArgumentException.class);

        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        LocalCaptchaStorage storage = new LocalCaptchaStorage(mutableClock(now), 3);

        String k1 = storage.buildTokenKey("k1");
        String k2 = storage.buildTokenKey("k2");
        String k3 = storage.buildTokenKey("k3");
        String k4 = storage.buildTokenKey("k4");
        String k5 = storage.buildTokenKey("k5");

        storage.putAnswer(k1, "a1", 5);
        storage.putAnswer(k2, "a2", 60);
        storage.putAnswer(k3, "a3", 60);
        assertThat(storage.size()).isEqualTo(3);

        // k1 过期后达到上限写入 k4：先清理过期条目，不应误删存活的 k2/k3
        now.addAndGet(6_000L);
        storage.putAnswer(k4, "a4", 60);
        assertThat(storage.size()).isEqualTo(3);
        assertThat(storage.getAnswer(k1)).isNull();
        assertThat(storage.getAnswer(k2)).isEqualTo("a2");
        assertThat(storage.getAnswer(k3)).isEqualTo("a3");
        assertThat(storage.getAnswer(k4)).isEqualTo("a4");

        // 全部存活且达到上限时写入 k5：淘汰最旧条目 k2，保持有界容量
        storage.putAnswer(k5, "a5", 60);
        assertThat(storage.size()).isEqualTo(3);
        assertThat(storage.getAnswer(k2)).isNull();
        assertThat(storage.getAnswer(k3)).isEqualTo("a3");
        assertThat(storage.getAnswer(k4)).isEqualTo("a4");
        assertThat(storage.getAnswer(k5)).isEqualTo("a5");
    }

    private Clock mutableClock(AtomicLong millis) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(millis.get());
            }

            @Override
            public long millis() {
                return millis.get();
            }
        };
    }
}
