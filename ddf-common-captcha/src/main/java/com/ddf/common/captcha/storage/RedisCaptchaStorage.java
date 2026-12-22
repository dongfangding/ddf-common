package com.ddf.common.captcha.storage;

import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 基于 Redis 的统一 {@link CaptchaStorage} 适配器。
 *
 * @author snowball
 * @version 1.0
 */
public class RedisCaptchaStorage implements CaptchaStorage {

    private final StringRedisTemplate stringRedisTemplate;
    private final RedisTemplateHelper redisTemplateHelper;

    public RedisCaptchaStorage(StringRedisTemplate stringRedisTemplate, RedisTemplateHelper redisTemplateHelper) {
        this.stringRedisTemplate = Objects.requireNonNull(stringRedisTemplate, "stringRedisTemplate");
        this.redisTemplateHelper = Objects.requireNonNull(redisTemplateHelper, "redisTemplateHelper");
    }

    @Override
    public void putAnswer(String tokenKey, String answer, long expireSeconds) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey)) {
            throw new IllegalArgumentException("非法的验证码 Key: " + tokenKey);
        }
        String normalizedAnswer = answer == null ? "" : answer.toLowerCase(Locale.ROOT);
        stringRedisTemplate.opsForValue().set(tokenKey, normalizedAnswer, Duration.ofSeconds(expireSeconds));
    }

    @Override
    public String getAnswer(String tokenKey) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey)) {
            return null;
        }
        return stringRedisTemplate.opsForValue().get(tokenKey);
    }

    @Override
    public void deleteAnswer(String tokenKey) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey)) {
            return;
        }
        stringRedisTemplate.delete(tokenKey);
    }

    @Override
    public boolean consumeAnswer(String tokenKey, String expectedCode) {
        if (!CaptchaStorage.isValidAnswerKey(tokenKey) || expectedCode == null || expectedCode.isBlank()) {
            return false;
        }
        String cachedAnswer = stringRedisTemplate.opsForValue().getAndDelete(tokenKey);
        if (cachedAnswer == null) {
            return false;
        }
        return cachedAnswer.equalsIgnoreCase(expectedCode);
    }

    @Override
    public void putVerification(String uuid, String verification, long expireSeconds) {
        if (StringUtils.isAnyBlank(uuid, verification)) {
            throw new IllegalArgumentException("验证码 uuid 与 verification 均不能为空");
        }
        stringRedisTemplate.opsForValue().set(verificationKey(uuid), verification, Duration.ofSeconds(expireSeconds));
    }

    @Override
    public boolean consumeVerification(String uuid, String verification) {
        if (StringUtils.isAnyBlank(uuid, verification)) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplateHelper.stringDeleteWithCheckValue(verificationKey(uuid), verification));
    }

    private String verificationKey(String uuid) {
        return CaptchaStorage.buildVerificationKey(uuid);
    }
}
