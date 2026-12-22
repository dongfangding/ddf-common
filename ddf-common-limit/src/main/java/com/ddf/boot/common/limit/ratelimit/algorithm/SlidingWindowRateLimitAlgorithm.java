package com.ddf.boot.common.limit.ratelimit.algorithm;

import com.ddf.boot.common.limit.ratelimit.config.RateLimitProperties;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import com.ddf.boot.common.redis.response.AccessLimitResponse;
import java.util.Objects;

/**
 * 基于 Redis Lua 滑动窗口脚本的限流算法适配器（消费 {@code max} 与 {@code windowSeconds}）。
 *
 * @author snowball
 * @version 1.0
 */
public class SlidingWindowRateLimitAlgorithm implements RateLimitAlgorithm {

    /**
     * 滑动窗口限流算法标识与默认 Spring Bean 名称
     */
    public static final String ALGORITHM = "slidingWindow";

    private final RedisTemplateHelper redisTemplateHelper;

    public SlidingWindowRateLimitAlgorithm(RedisTemplateHelper redisTemplateHelper) {
        this.redisTemplateHelper = Objects.requireNonNull(redisTemplateHelper, "redisTemplateHelper");
    }

    @Override
    public String getAlgorithm() {
        return ALGORITHM;
    }

    @Override
    public boolean isNotControlled(int max, int rate) {
        return max <= RateLimitProperties.NOT_CONTROL;
    }

    @Override
    public boolean tryAcquire(RateLimitContext context) {
        int windowSeconds = context.getWindowSeconds() > 0 ? context.getWindowSeconds() : 1;
        AccessLimitResponse response = redisTemplateHelper.sliderWindowAccess(
                context.getKey(), context.getMax(), windowSeconds);
        return response == null || !response.isLimited();
    }
}
