package com.ddf.boot.common.limit.ratelimit.algorithm;

import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import com.ddf.boot.common.redis.request.LeakyBucketRateLimitRequest;
import com.ddf.boot.common.redis.response.AccessLimitResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateLimiterConfig;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 三种内置 {@link RateLimitAlgorithm} 适配器契约测试（令牌桶、滑动窗口、漏桶）。
 */
class RateLimitAlgorithmTest {

    @Test
    void tokenBucketShouldDelegateMaxAndRate() {
        RedisTemplateHelper helper = mock(RedisTemplateHelper.class);
        when(helper.tokenBucketRateLimitAcquire("app:api:create", 10, 5)).thenReturn(true);

        TokenBucketRateLimitAlgorithm algorithm = new TokenBucketRateLimitAlgorithm(helper);
        RateLimitContext ctx = RateLimitContext.builder().key("app:api:create").max(10).rate(5).build();

        assertThat(algorithm.getAlgorithm()).isEqualTo(TokenBucketRateLimitAlgorithm.ALGORITHM);
        assertThat(algorithm.tryAcquire(ctx)).isTrue();
        verify(helper).tokenBucketRateLimitAcquire("app:api:create", 10, 5);
    }

    @Test
    void slidingWindowShouldDelegateMaxAndWindowSeconds() {
        RedisTemplateHelper helper = mock(RedisTemplateHelper.class);
        AccessLimitResponse allowed = new AccessLimitResponse();
        allowed.setLimited(false);
        AccessLimitResponse denied = new AccessLimitResponse();
        denied.setLimited(true);
        when(helper.sliderWindowAccess("app:api:pay", 20, 60)).thenReturn(allowed, denied);

        SlidingWindowRateLimitAlgorithm algorithm = new SlidingWindowRateLimitAlgorithm(helper);
        RateLimitContext ctx = RateLimitContext.builder().key("app:api:pay").max(20).windowSeconds(60).build();

        assertThat(algorithm.getAlgorithm()).isEqualTo(SlidingWindowRateLimitAlgorithm.ALGORITHM);
        assertThat(algorithm.tryAcquire(ctx)).isTrue();
        assertThat(algorithm.tryAcquire(ctx)).isFalse();
    }

    @Test
    void leakyBucketShouldBuildRequestWithoutExtraPrefix() {
        RedisTemplateHelper helper = mock(RedisTemplateHelper.class);
        when(helper.leakyBucketRateLimitAcquire(any())).thenReturn(true);

        LeakyBucketRateLimitAlgorithm algorithm = new LeakyBucketRateLimitAlgorithm(helper);
        RateLimitContext ctx = RateLimitContext.builder().key("app:api:sms").rate(3).windowSeconds(10).build();

        assertThat(algorithm.getAlgorithm()).isEqualTo(LeakyBucketRateLimitAlgorithm.ALGORITHM);
        assertThat(algorithm.tryAcquire(ctx)).isTrue();

        ArgumentCaptor<LeakyBucketRateLimitRequest> captor = ArgumentCaptor.forClass(LeakyBucketRateLimitRequest.class);
        verify(helper).leakyBucketRateLimitAcquire(captor.capture());
        assertThat(captor.getValue().getKey()).isEqualTo("app:api:sms");
        assertThat(captor.getValue().getRate()).isEqualTo(3L);
        assertThat(captor.getValue().getRateIntervalSeconds()).isEqualTo(10L);
    }

    @Test
    void builtInAlgorithmsShouldEvaluateIsNotControlledByConsumedParameters() {
        RedisTemplateHelper helper = mock(RedisTemplateHelper.class);
        TokenBucketRateLimitAlgorithm tokenBucket = new TokenBucketRateLimitAlgorithm(helper);
        SlidingWindowRateLimitAlgorithm slidingWindow = new SlidingWindowRateLimitAlgorithm(helper);
        LeakyBucketRateLimitAlgorithm leakyBucket = new LeakyBucketRateLimitAlgorithm(helper);

        // 令牌桶需要 max 与 rate 同时大于 0
        assertThat(tokenBucket.isNotControlled(0, 5)).isTrue();
        assertThat(tokenBucket.isNotControlled(10, 0)).isTrue();
        assertThat(tokenBucket.isNotControlled(10, 5)).isFalse();

        // 滑动窗口仅消费 max
        assertThat(slidingWindow.isNotControlled(0, 5)).isTrue();
        assertThat(slidingWindow.isNotControlled(10, 0)).isFalse();

        // 漏桶仅消费 rate
        assertThat(leakyBucket.isNotControlled(10, 0)).isTrue();
        assertThat(leakyBucket.isNotControlled(0, 5)).isFalse();
    }

    @Test
    void leakyBucketShouldAllowSubsequentRequestsAndUpdateRateOnConfigChange() {
        StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
        RedissonClient redissonClient = mock(RedissonClient.class);
        RRateLimiter limiter = mock(RRateLimiter.class);
        when(redissonClient.getRateLimiter("app:api:sms:leakyBucket")).thenReturn(limiter);
        // 第 1 次初始化返回 true，第 2、3 次 key 已存在返回 false
        when(limiter.trySetRate(RateType.OVERALL, 3L, Duration.ofSeconds(10L), Duration.ofSeconds(60L)))
                .thenReturn(true, false);
        when(limiter.trySetRate(RateType.OVERALL, 6L, Duration.ofSeconds(10L), Duration.ofSeconds(60L)))
                .thenReturn(false);
        when(limiter.getConfig()).thenReturn(
                new RateLimiterConfig(RateType.OVERALL, 10_000L, 3L),
                new RateLimiterConfig(RateType.OVERALL, 10_000L, 3L)
        );
        when(limiter.tryAcquire(1L)).thenReturn(true, true, true);

        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);
        LeakyBucketRateLimitAlgorithm algorithm = new LeakyBucketRateLimitAlgorithm(helper);
        RateLimitContext firstCtx = RateLimitContext.builder()
                .key("app:api:sms:leakyBucket")
                .rate(3)
                .windowSeconds(10)
                .build();
        RateLimitContext updatedCtx = RateLimitContext.builder()
                .key("app:api:sms:leakyBucket")
                .rate(6)
                .windowSeconds(10)
                .build();

        assertThat(algorithm.tryAcquire(firstCtx)).isTrue();
        assertThat(algorithm.tryAcquire(firstCtx)).isTrue();
        verify(limiter, never()).setRate(any(RateType.class), anyLong(), any(Duration.class), any(Duration.class));

        assertThat(algorithm.tryAcquire(updatedCtx)).isTrue();
        verify(limiter).setRate(RateType.OVERALL, 6L, Duration.ofSeconds(10L), Duration.ofSeconds(60L));
    }
}
