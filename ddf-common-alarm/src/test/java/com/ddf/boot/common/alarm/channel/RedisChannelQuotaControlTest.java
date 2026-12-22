package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import com.ddf.boot.common.redis.response.AccessLimitResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RedisChannelQuotaControl} 每日配额控制测试。
 */
class RedisChannelQuotaControlTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-15T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void shouldFormatDailyKeyAndRespectLimitFlag() {
        RedisTemplateHelper helper = mock(RedisTemplateHelper.class);
        AccessLimitResponse allowed = new AccessLimitResponse();
        allowed.setLimited(false);
        AccessLimitResponse limited = new AccessLimitResponse();
        limited.setLimited(true);

        when(helper.stringIncrWithLimit("limit:alarm:quota:dingtalk:CODE_EXCEPTION:20261215", 1L, 100L, 172800L))
                .thenReturn(allowed, limited);

        RedisChannelQuotaControl control = new RedisChannelQuotaControl(helper, FIXED_CLOCK);

        assertThat(control.tryAcquireDailyQuota("dingtalk:CODE_EXCEPTION", 100)).isTrue();
        assertThat(control.tryAcquireDailyQuota("dingtalk:CODE_EXCEPTION", 100)).isFalse();
    }

    @Test
    void shouldBypassRedisWhenDailyLimitIsNonPositive() {
        RedisTemplateHelper helper = mock(RedisTemplateHelper.class);
        RedisChannelQuotaControl control = new RedisChannelQuotaControl(helper, FIXED_CLOCK);

        assertThat(control.tryAcquireDailyQuota("dingtalk:CODE_EXCEPTION", 0)).isTrue();
        verifyNoInteractions(helper);
    }

    @Test
    void shouldUseDateUtilsClockInSingleArgConstructor() {
        RedisTemplateHelper helper = mock(RedisTemplateHelper.class);
        AccessLimitResponse allowed = new AccessLimitResponse();
        allowed.setLimited(false);
        String expectedDay = LocalDate.now(DateUtils.CLOCK).format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        when(helper.stringIncrWithLimit("limit:alarm:quota:dingtalk:CODE_EXCEPTION:" + expectedDay, 1L, 10L, 172800L))
                .thenReturn(allowed);

        RedisChannelQuotaControl control = new RedisChannelQuotaControl(helper);

        assertThat(control.tryAcquireDailyQuota("dingtalk:CODE_EXCEPTION", 10)).isTrue();
    }
}
