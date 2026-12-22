package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.alarm.enums.AlarmRedisKeyEnum;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import com.ddf.boot.common.redis.response.AccessLimitResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * 基于 Redis 原子自增的默认渠道每日配额实现。
 *
 * @author snowball
 * @version 1.0
 */
public class RedisChannelQuotaControl implements ChannelQuotaControl {

    private static final DateTimeFormatter YYYY_MM_DD = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final RedisTemplateHelper redisTemplateHelper;
    private final Clock clock;

    /**
     * 使用全局默认时钟 {@link DateUtils#CLOCK} 构造渠道每日配额控制器。
     *
     * @param redisTemplateHelper Redis 辅助组件
     */
    public RedisChannelQuotaControl(RedisTemplateHelper redisTemplateHelper) {
        this(redisTemplateHelper, DateUtils.CLOCK);
    }

    /**
     * 使用指定时钟构造渠道每日配额控制器（便于单元测试固定自然日）。
     *
     * @param redisTemplateHelper Redis 辅助组件
     * @param clock 用于计算当日日期分片的时钟
     */
    public RedisChannelQuotaControl(RedisTemplateHelper redisTemplateHelper, Clock clock) {
        this.redisTemplateHelper = Objects.requireNonNull(redisTemplateHelper, "redisTemplateHelper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean tryAcquireDailyQuota(String quotaKey, int dailyLimit) {
        if (dailyLimit <= 0) {
            return true;
        }
        String day = LocalDate.now(clock).format(YYYY_MM_DD);
        String redisKey = AlarmRedisKeyEnum.CHANNEL_DAILY_QUOTA.getKey(quotaKey, day);
        AccessLimitResponse response = redisTemplateHelper.stringIncrWithLimit(
                redisKey, 1L, (long) dailyLimit, AlarmRedisKeyEnum.CHANNEL_DAILY_QUOTA.getTtl().toSeconds());
        return response == null || !response.isLimited();
    }
}
