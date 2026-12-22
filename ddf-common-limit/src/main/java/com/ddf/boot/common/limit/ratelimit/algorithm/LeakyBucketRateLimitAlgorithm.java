package com.ddf.boot.common.limit.ratelimit.algorithm;

import com.ddf.boot.common.limit.ratelimit.config.RateLimitProperties;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import com.ddf.boot.common.redis.request.LeakyBucketRateLimitRequest;
import java.util.Objects;

/**
 * 基于 Redisson 限流器的漏桶限流算法适配器（消费 {@code rate} 与 {@code windowSeconds}）。
 *
 * @author snowball
 * @version 1.0
 */
public class LeakyBucketRateLimitAlgorithm implements RateLimitAlgorithm {

    /**
     * 漏桶限流算法标识与默认 Spring Bean 名称
     */
    public static final String ALGORITHM = "leakyBucket";

    private final RedisTemplateHelper redisTemplateHelper;

    public LeakyBucketRateLimitAlgorithm(RedisTemplateHelper redisTemplateHelper) {
        this.redisTemplateHelper = Objects.requireNonNull(redisTemplateHelper, "redisTemplateHelper");
    }

    @Override
    public String getAlgorithm() {
        return ALGORITHM;
    }

    @Override
    public boolean isNotControlled(int max, int rate) {
        return rate <= RateLimitProperties.NOT_CONTROL;
    }

    @Override
    public boolean tryAcquire(RateLimitContext context) {
        int windowSeconds = context.getWindowSeconds() > 0 ? context.getWindowSeconds() : 1;
        LeakyBucketRateLimitRequest request = LeakyBucketRateLimitRequest.builder()
                .key(context.getKey())
                .rate(context.getRate())
                .rateIntervalSeconds(windowSeconds)
                .ignorePrefix(true)
                .build();
        return redisTemplateHelper.leakyBucketRateLimitAcquire(request);
    }
}
