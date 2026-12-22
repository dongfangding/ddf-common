package com.ddf.boot.common.alarm.enums;

import com.ddf.boot.common.api.constraint.redis.RedisKeyConstraint;
import com.ddf.boot.common.api.constraint.redis.RedisShardingRule;
import com.ddf.boot.common.api.enums.RedisKeyTypeEnum;
import java.time.Duration;

/**
 * 告警模块 Redis Key 统一约束定义。
 *
 * @author snowball
 * @version 1.0
 */
public enum AlarmRedisKeyEnum implements RedisKeyConstraint {

    /**
     * 告警静默窗口去重 Key（由 {@link com.ddf.boot.common.alarm.channel.RedisAlarmFrequencyControl} 在配置应用名时追加 {@code {applicationName}:} 前缀）
     * %s 告警去重键（如 exception:order-app:500、log:order-app:com.example.Foo、biz:pay-timeout）
     */
    ALARM_SILENCE_WINDOW("alarm:silence:%s", Duration.ofMinutes(5), RedisKeyTypeEnum.STRING),

    /**
     * 渠道每日发送配额 Key（按渠道、场景与机器人令牌摘要隔离）
     * %s 配额维度标识（如 dingtalk:CODE_EXCEPTION:a1b2c3d4e5f60708）
     * %s yyyyMMdd
     */
    CHANNEL_DAILY_QUOTA("limit:alarm:quota:%s:%s", Duration.ofDays(2), RedisKeyTypeEnum.STRING),

    ;

    /**
     * Redis Key 模板
     */
    private final String template;
    /**
     * Key 过期时长
     */
    private final Duration ttl;
    /**
     * Redis 数据结构类型
     */
    private final RedisKeyTypeEnum keyType;

    AlarmRedisKeyEnum(String template, Duration ttl, RedisKeyTypeEnum keyType) {
        this.template = template;
        this.ttl = ttl;
        this.keyType = keyType;
    }

    @Override
    public String getTemplate() {
        return template;
    }

    @Override
    public Duration getTtl() {
        return ttl;
    }

    @Override
    public RedisKeyTypeEnum getRedisKeyType() {
        return keyType;
    }

    @Override
    public Class getClazz() {
        return null;
    }

    @Override
    public RedisShardingRule getRedisShardingRule() {
        return null;
    }
}
