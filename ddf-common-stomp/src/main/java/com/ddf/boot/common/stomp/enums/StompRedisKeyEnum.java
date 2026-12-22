package com.ddf.boot.common.stomp.enums;

import com.ddf.boot.common.api.constraint.redis.RedisKeyConstraint;
import com.ddf.boot.common.api.constraint.redis.RedisShardingRule;
import com.ddf.boot.common.api.enums.RedisKeyTypeEnum;
import java.time.Duration;

/**
 * STOMP 模块 Redis Key / Topic 统一约束定义。
 *
 * @author snowball
 * @version 1.0
 */
public enum StompRedisKeyEnum implements RedisKeyConstraint {

    /**
     * 跨实例 STOMP 广播 Topic 名称（结合 {@code ApplicationNamedKeyGenerator.genKey(...)} 隔离多应用）
     */
    BROADCAST("stomp:broadcast", null, RedisKeyTypeEnum.STRING);

    /**
     * Redis Key / Topic 模板
     */
    private final String template;
    /**
     * Key 过期时长（Topic 场景为 {@code null}）
     */
    private final Duration ttl;
    /**
     * Redis 数据结构类型
     */
    private final RedisKeyTypeEnum keyType;

    StompRedisKeyEnum(String template, Duration ttl, RedisKeyTypeEnum keyType) {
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
