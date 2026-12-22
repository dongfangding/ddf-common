package com.ddf.boot.common.alarm.channel;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RedisAlarmFrequencyControl} 静默窗口测试。
 */
class RedisAlarmFrequencyControlTest {

    @Test
    void shouldUseAlarmRedisKeyEnumAndProvidedDuration() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent("alarm:silence:exception:500", "1", Duration.ofMinutes(3)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);

        RedisAlarmFrequencyControl control = new RedisAlarmFrequencyControl(template);

        assertThat(control.tryAcquire("exception:500", Duration.ofMinutes(3))).isTrue();
        assertThat(control.tryAcquire("exception:500", Duration.ofMinutes(3))).isFalse();
        verify(valueOps, org.mockito.Mockito.times(2))
                .setIfAbsent("alarm:silence:exception:500", "1", Duration.ofMinutes(3));
    }

    @Test
    void shouldPrefixApplicationNameToIsolateCustomDedupKeysAcrossApplications() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent("order-app:alarm:silence:biz:pay-timeout", "1", Duration.ofMinutes(5)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);
        when(valueOps.setIfAbsent("pay-app:alarm:silence:biz:pay-timeout", "1", Duration.ofMinutes(5)))
                .thenReturn(Boolean.TRUE);
        when(valueOps.setIfAbsent("alarm:silence:biz:pay-timeout", "1", Duration.ofMinutes(5)))
                .thenReturn(Boolean.TRUE);

        RedisAlarmFrequencyControl orderControl = new RedisAlarmFrequencyControl(template, "order-app");
        RedisAlarmFrequencyControl payControl = new RedisAlarmFrequencyControl(template, "pay-app");
        RedisAlarmFrequencyControl blankAppControl = new RedisAlarmFrequencyControl(template, "   ");

        assertThat(orderControl.tryAcquire("biz:pay-timeout", Duration.ofMinutes(5))).isTrue();
        assertThat(orderControl.tryAcquire("biz:pay-timeout", Duration.ofMinutes(5))).isFalse();
        assertThat(payControl.tryAcquire("biz:pay-timeout", Duration.ofMinutes(5))).isTrue();
        assertThat(blankAppControl.tryAcquire("biz:pay-timeout", Duration.ofMinutes(5))).isTrue();

        verify(valueOps, org.mockito.Mockito.times(2))
                .setIfAbsent("order-app:alarm:silence:biz:pay-timeout", "1", Duration.ofMinutes(5));
        verify(valueOps).setIfAbsent("pay-app:alarm:silence:biz:pay-timeout", "1", Duration.ofMinutes(5));
        verify(valueOps).setIfAbsent("alarm:silence:biz:pay-timeout", "1", Duration.ofMinutes(5));
    }

    @Test
    void shouldAllowImmediatelyWhenSilenceWindowIsNonPositive() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        RedisAlarmFrequencyControl control = new RedisAlarmFrequencyControl(template);

        assertThat(control.tryAcquire("exception:500", Duration.ZERO)).isTrue();
        assertThat(control.tryAcquire("exception:500", null)).isTrue();
        verifyNoInteractions(template);
    }
}
