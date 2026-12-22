package com.ddf.common.captcha.storage;

import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RedisCaptchaStorage} 安全前缀校验与原子核销测试。
 */
class RedisCaptchaStorageTest {

    private StringRedisTemplate stringRedisTemplate;
    private ValueOperations<String, String> valueOperations;
    private RedisTemplateHelper redisTemplateHelper;
    private RedisCaptchaStorage storage;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        stringRedisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        redisTemplateHelper = mock(RedisTemplateHelper.class);
        storage = new RedisCaptchaStorage(stringRedisTemplate, redisTemplateHelper);
    }

    @Test
    void putAnswerShouldStoreLowercaseAndRejectIllegalKey() {
        String key = storage.buildTokenKey("token-1");
        storage.putAnswer(key, "Ab3D", 300);
        verify(valueOperations).set(key, "ab3d", Duration.ofSeconds(300));

        assertThatThrownBy(() -> storage.putAnswer("user:1", "Ab3D", 300))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.putAnswer("RUNNING:CAPTCHA:abc:verification", "Ab3D", 300))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void getDeleteConsumeShouldRejectArbitraryOrVerificationKeysWithoutTouchingRedis() {
        String[] illegalKeys = {
                null,
                "",
                "user:token:999",
                "RUNNING:CAPTCHA",
                "RUNNING:CAPTCHA:",
                "RUNNING:CAPTCHA:   ",
                "RUNNING:CAPTCHA:token-1:verification"
        };
        for (String key : illegalKeys) {
            assertThat(storage.getAnswer(key)).isNull();
            storage.deleteAnswer(key);
            assertThat(storage.consumeAnswer(key, "ab3d")).isFalse();
        }
        verifyNoInteractions(stringRedisTemplate, redisTemplateHelper);
    }

    @Test
    void consumeAnswerShouldAtomicallyGetAndDeleteOnFirstAttemptToPreventBruteForce() {
        String key = storage.buildTokenKey("token-2");
        when(valueOperations.getAndDelete(key)).thenReturn("ab3d", (String) null);

        // 首次校验忽略大小写成功，并已原子删除
        assertThat(storage.consumeAnswer(key, "AB3d")).isTrue();
        // 重放失败
        assertThat(storage.consumeAnswer(key, "ab3d")).isFalse();
        // 空白验证码直接返回 false 且不访问 Redis
        assertThat(storage.consumeAnswer(key, "  ")).isFalse();
        verify(valueOperations, org.mockito.Mockito.times(2)).getAndDelete(key);

        // 首次输入错误验证码也会通过 getAndDelete 立即作废，后续输入正确答案同样失败
        String bruteForceKey = storage.buildTokenKey("token-bf");
        when(valueOperations.getAndDelete(bruteForceKey)).thenReturn("1234", (String) null);
        assertThat(storage.consumeAnswer(bruteForceKey, "9999")).isFalse();
        assertThat(storage.consumeAnswer(bruteForceKey, "1234")).isFalse();
        verify(valueOperations, org.mockito.Mockito.times(2)).getAndDelete(bruteForceKey);
    }

    @Test
    void verificationKeyShouldNotDoublePrefixWhenUuidAlreadyHasAnswerPrefix() {
        String prefixedUuid = storage.buildTokenKey("u-prefixed");
        storage.putVerification(prefixedUuid, "v-token", 120);
        verify(valueOperations).set("RUNNING:CAPTCHA:u-prefixed:verification", "v-token", Duration.ofSeconds(120));

        when(redisTemplateHelper.stringDeleteWithCheckValue("RUNNING:CAPTCHA:u-prefixed:verification", "v-token"))
                .thenReturn(true, false);
        assertThat(storage.consumeVerification(prefixedUuid, "v-token")).isTrue();
        assertThat(storage.consumeVerification(prefixedUuid, "v-token")).isFalse();
    }

    @Test
    void verificationMethodsShouldValidateBlankInputsWithoutTouchingRedis() {
        assertThatThrownBy(() -> storage.putVerification(null, "v1", 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.putVerification("  ", "v1", 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.putVerification("u1", null, 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.putVerification("u1", " ", 60))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(storage.consumeVerification(null, "v1")).isFalse();
        assertThat(storage.consumeVerification("  ", "v1")).isFalse();
        assertThat(storage.consumeVerification("u1", null)).isFalse();
        assertThat(storage.consumeVerification("u1", " ")).isFalse();
        verifyNoInteractions(stringRedisTemplate, redisTemplateHelper);

        storage.putVerification("u1", "v1", 120);
        verify(valueOperations).set("RUNNING:CAPTCHA:u1:verification", "v1", Duration.ofSeconds(120));

        when(redisTemplateHelper.stringDeleteWithCheckValue("RUNNING:CAPTCHA:u1:verification", "v1"))
                .thenReturn(true, false);
        assertThat(storage.consumeVerification("u1", "v1")).isTrue();
        assertThat(storage.consumeVerification("u1", "v1")).isFalse();
    }
}
