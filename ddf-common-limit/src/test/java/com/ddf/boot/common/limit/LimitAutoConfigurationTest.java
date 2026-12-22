package com.ddf.boot.common.limit;

import com.ddf.boot.common.limit.ratelimit.algorithm.LeakyBucketRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.SlidingWindowRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.TokenBucketRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.handler.RateLimitAspect;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link LimitAutoConfiguration} 条件装配与 {@link RateLimitAspect} 优先级测试。
 */
class LimitAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(LimitAutoConfiguration.class));

    @Test
    void shouldBackOffCleanlyWhenRedisTemplateHelperIsAbsent() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RateLimitAlgorithm.class);
        });
    }

    @Test
    void shouldRegisterThreeBuiltInAlgorithmsWhenRedisTemplateHelperIsPresent() {
        contextRunner
                .withBean(RedisTemplateHelper.class, () -> mock(RedisTemplateHelper.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean(TokenBucketRateLimitAlgorithm.ALGORITHM);
                    assertThat(context).hasBean(SlidingWindowRateLimitAlgorithm.ALGORITHM);
                    assertThat(context).hasBean(LeakyBucketRateLimitAlgorithm.ALGORITHM);
                });
    }

    @Test
    void shouldYieldToCustomAlgorithmBean() {
        RateLimitAlgorithm custom = mock(RateLimitAlgorithm.class);
        contextRunner
                .withBean(RedisTemplateHelper.class, () -> mock(RedisTemplateHelper.class))
                .withBean(TokenBucketRateLimitAlgorithm.ALGORITHM, RateLimitAlgorithm.class, () -> custom)
                .run(context -> {
                    assertThat(context.getBean(TokenBucketRateLimitAlgorithm.ALGORITHM)).isSameAs(custom);
                    assertThat(context).hasBean(SlidingWindowRateLimitAlgorithm.ALGORITHM);
                    assertThat(context).hasBean(LeakyBucketRateLimitAlgorithm.ALGORITHM);
                });
    }

    @Test
    void rateLimitAspectShouldDeclareHighPriorityOrder() {
        Order order = RateLimitAspect.class.getAnnotation(Order.class);
        assertThat(order).isNotNull();
        assertThat(order.value()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 20);
    }
}
