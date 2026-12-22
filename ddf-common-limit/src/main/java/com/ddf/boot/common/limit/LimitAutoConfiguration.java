package com.ddf.boot.common.limit;

import com.ddf.boot.common.limit.ratelimit.algorithm.LeakyBucketRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.SlidingWindowRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.TokenBucketRateLimitAlgorithm;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 限流模块自动配置：注册令牌桶、滑动窗口、漏桶三种内置 {@link RateLimitAlgorithm} 适配器。
 *
 * @author dongfang.ding
 * @version 1.0
 * @since 2021/02/23 17:56
 */
@AutoConfiguration(afterName = "com.ddf.boot.common.redis.config.RedisCustomizeAutoConfiguration")
@ConditionalOnBean(RedisTemplateHelper.class)
public class LimitAutoConfiguration {

    @Bean(name = TokenBucketRateLimitAlgorithm.ALGORITHM)
    @ConditionalOnMissingBean(name = TokenBucketRateLimitAlgorithm.ALGORITHM)
    public RateLimitAlgorithm tokenBucketRateLimitAlgorithm(RedisTemplateHelper redisTemplateHelper) {
        return new TokenBucketRateLimitAlgorithm(redisTemplateHelper);
    }

    @Bean(name = SlidingWindowRateLimitAlgorithm.ALGORITHM)
    @ConditionalOnMissingBean(name = SlidingWindowRateLimitAlgorithm.ALGORITHM)
    public RateLimitAlgorithm slidingWindowRateLimitAlgorithm(RedisTemplateHelper redisTemplateHelper) {
        return new SlidingWindowRateLimitAlgorithm(redisTemplateHelper);
    }

    @Bean(name = LeakyBucketRateLimitAlgorithm.ALGORITHM)
    @ConditionalOnMissingBean(name = LeakyBucketRateLimitAlgorithm.ALGORITHM)
    public RateLimitAlgorithm leakyBucketRateLimitAlgorithm(RedisTemplateHelper redisTemplateHelper) {
        return new LeakyBucketRateLimitAlgorithm(redisTemplateHelper);
    }
}
