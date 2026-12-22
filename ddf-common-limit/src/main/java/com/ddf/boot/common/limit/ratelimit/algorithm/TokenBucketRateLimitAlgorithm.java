package com.ddf.boot.common.limit.ratelimit.algorithm;

import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import java.util.Objects;

/**
 * 基于 Redis Lua 令牌桶脚本的默认限流算法适配器。
 */
public class TokenBucketRateLimitAlgorithm implements RateLimitAlgorithm {

    public static final String ALGORITHM = "tokenBucket";

    private final RedisTemplateHelper redisTemplateHelper;

    public TokenBucketRateLimitAlgorithm(RedisTemplateHelper redisTemplateHelper) {
        this.redisTemplateHelper = Objects.requireNonNull(redisTemplateHelper, "redisTemplateHelper");
    }

    @Override
    public String getAlgorithm() {
        return ALGORITHM;
    }

    @Override
    public boolean tryAcquire(RateLimitContext context) {
        return redisTemplateHelper.tokenBucketRateLimitAcquire(
                context.getKey(), context.getMax(), context.getRate());
    }
}
