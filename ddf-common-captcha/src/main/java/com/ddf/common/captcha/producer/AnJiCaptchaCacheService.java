package com.ddf.common.captcha.producer;

import com.anji.captcha.service.CaptchaCacheService;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * AnJi 滑块/点选验证码缓存 SPI 适配器（统一使用 {@link StringRedisTemplate}，不再额外依赖第三套 Redis 客户端）。
 *
 * @author Snowball
 * @version 1.0
 */
public class AnJiCaptchaCacheService implements CaptchaCacheService {

    private final StringRedisTemplate stringRedisTemplate;

    public AnJiCaptchaCacheService() {
        this.stringRedisTemplate = null;
    }

    public AnJiCaptchaCacheService(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public void set(String key, String value, long expiresInSeconds) {
        requireRedisTemplate().opsForValue().set(key, value, Duration.ofSeconds(expiresInSeconds));
    }

    @Override
    public boolean exists(String key) {
        return Boolean.TRUE.equals(requireRedisTemplate().hasKey(key));
    }

    @Override
    public void delete(String key) {
        requireRedisTemplate().delete(key);
    }

    @Override
    public String get(String key) {
        return requireRedisTemplate().opsForValue().get(key);
    }

    @Override
    public Long increment(String key, long val) {
        return requireRedisTemplate().opsForValue().increment(key, val);
    }

    @Override
    public String type() {
        return "redis";
    }

    private StringRedisTemplate requireRedisTemplate() {
        if (stringRedisTemplate == null) {
            throw new IllegalStateException("AnJiCaptchaCacheService 未配置 StringRedisTemplate，请检查 Redis 配置");
        }
        return stringRedisTemplate;
    }
}
