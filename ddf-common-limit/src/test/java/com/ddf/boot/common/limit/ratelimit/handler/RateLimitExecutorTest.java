package com.ddf.boot.common.limit.ratelimit.handler;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.limit.exception.LimitExceptionCode;
import com.ddf.boot.common.limit.ratelimit.algorithm.LeakyBucketRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitContext;
import com.ddf.boot.common.limit.ratelimit.algorithm.SlidingWindowRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.TokenBucketRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.annotation.MultiRateLimit;
import com.ddf.boot.common.limit.ratelimit.annotation.RateLimit;
import com.ddf.boot.common.limit.ratelimit.config.RateLimitProperties;
import com.ddf.boot.common.limit.ratelimit.event.RateLimitTriggeredEvent;
import com.ddf.boot.common.limit.ratelimit.extra.RateLimitPropertiesCollect;
import com.ddf.boot.common.limit.ratelimit.keygenerator.RateLimitKeyGenerator;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link RateLimitExecutor} 深模块纯内存行为测试：不可变配置快照、全局回退、多规则 continue、
 * SpEL 条件过滤、三算法参数路由及事件发布。
 */
class RateLimitExecutorTest {

    @Test
    void cloudRefreshShouldUseSnapshotWithoutMutatingSingletonProperties() throws Exception {
        RateLimitProperties singleton = new RateLimitProperties();
        singleton.setCloudRefresh(true);
        singleton.setKeyGenerator("defaultKey");
        singleton.setMax(1);
        singleton.setRate(1);

        RateLimitPropertiesCollect collect = new RateLimitPropertiesCollect() {
            @Override
            public String getKeyGenerator() {
                return "cloudKey";
            }

            @Override
            public Integer getMax() {
                return 50;
            }

            @Override
            public Integer getRate() {
                return 25;
            }
        };
        @SuppressWarnings("unchecked")
        ObjectProvider<RateLimitPropertiesCollect> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(collect);

        List<RateLimitContext> captured = new ArrayList<>();
        RateLimitExecutor executor = new RateLimitExecutor(
                singleton,
                provider,
                Map.of("cloudKey", (jp, ann, props) -> "k:" + props.getMax()),
                Map.of(TokenBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(TokenBucketRateLimitAlgorithm.ALGORITHM, captured, true)),
                null);

        Method method = DemoEndpoint.class.getDeclaredMethod("fallbackToGlobal");
        JoinPoint jp = mockJoinPoint(method);
        executor.execute(jp, DemoEndpoint.class, method, List.of(method.getAnnotation(RateLimit.class)));

        assertThat(captured).hasSize(1);
        assertThat(captured.get(0).getKey()).isEqualTo("k:50");
        assertThat(captured.get(0).getMax()).isEqualTo(50);
        assertThat(captured.get(0).getRate()).isEqualTo(25);
        // 单例配置字段绝不被原地篡改
        assertThat(singleton.getKeyGenerator()).isEqualTo("defaultKey");
        assertThat(singleton.getMax()).isEqualTo(1);
        assertThat(singleton.getRate()).isEqualTo(1);
    }

    @Test
    void multiRateLimitShouldContinuePastSkippedRulesAndSupportSlidingWindowAndLeakyBucket() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("k1");
        props.setMax(0);
        props.setRate(0);

        List<RateLimitContext> slidingCaptured = new ArrayList<>();
        List<RateLimitContext> leakyCaptured = new ArrayList<>();
        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("k1", (jp, ann, p) -> "key:" + ann.algorithm()),
                Map.of(
                        TokenBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(TokenBucketRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), true),
                        SlidingWindowRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(SlidingWindowRateLimitAlgorithm.ALGORITHM, slidingCaptured, true, (max, rate) -> max <= 0),
                        LeakyBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(LeakyBucketRateLimitAlgorithm.ALGORITHM, leakyCaptured, true, (max, rate) -> rate <= 0)
                ),
                null);

        Method method = DemoEndpoint.class.getDeclaredMethod("multiRules");
        JoinPoint jp = mockJoinPoint(method);
        List<RateLimit> rules = Arrays.asList(method.getAnnotation(MultiRateLimit.class).rules());

        executor.execute(jp, DemoEndpoint.class, method, rules);

        // 第一条 tokenBucket(rate=0) 被跳过后，不能 return 提前终止，后续滑窗与漏桶规则必须继续执行
        assertThat(slidingCaptured).hasSize(1);
        assertThat(slidingCaptured.get(0).getMax()).isEqualTo(10);
        assertThat(slidingCaptured.get(0).getWindowSeconds()).isEqualTo(30);

        assertThat(leakyCaptured).hasSize(1);
        assertThat(leakyCaptured.get(0).getRate()).isEqualTo(5);
        assertThat(leakyCaptured.get(0).getWindowSeconds()).isEqualTo(10);
    }

    @Test
    void conditionShouldFilterViaSimpleEvaluationContextAndPublishEventOnReject() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("k1");
        props.setMax(10);
        props.setRate(5);

        List<Object> events = new ArrayList<>();
        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("k1", (jp, ann, p) -> "app:order:submit"),
                Map.of(TokenBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(TokenBucketRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), false)),
                events::add);

        Method method = DemoEndpoint.class.getDeclaredMethod("conditionalLimit", boolean.class);
        RateLimit rule = method.getAnnotation(RateLimit.class);

        // vip=true 时条件 "#vip == false" 不成立，直接放行
        executor.execute(mockJoinPoint(method, true), DemoEndpoint.class, method, List.of(rule));
        assertThat(events).isEmpty();

        // vip=false 时触发限流并发布事件
        assertThatThrownBy(() -> executor.execute(mockJoinPoint(method, false), DemoEndpoint.class, method, List.of(rule)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(LimitExceptionCode.RATE_LIMIT.getCode());

        assertThat(events).hasSize(1);
        RateLimitTriggeredEvent event = (RateLimitTriggeredEvent) events.get(0);
        assertThat(event.getKey()).isEqualTo("app:order:submit");
        assertThat(event.getAlgorithm()).isEqualTo(TokenBucketRateLimitAlgorithm.ALGORITHM);
    }

    @Test
    void multiRateLimitWithSameKeyGeneratorShouldIsolateRedisKeysAcrossAlgorithms() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("sharedKey");
        props.setMax(0);
        props.setRate(0);

        List<RateLimitContext> tokenCaptured = new ArrayList<>();
        List<RateLimitContext> slidingCaptured = new ArrayList<>();
        List<RateLimitContext> leakyCaptured = new ArrayList<>();
        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("sharedKey", (jp, ann, p) -> "app:rate_limit:DemoEndpoint:combinedLimit"),
                Map.of(
                        TokenBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(TokenBucketRateLimitAlgorithm.ALGORITHM, tokenCaptured, true),
                        SlidingWindowRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(SlidingWindowRateLimitAlgorithm.ALGORITHM, slidingCaptured, true, (max, rate) -> max <= 0),
                        LeakyBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(LeakyBucketRateLimitAlgorithm.ALGORITHM, leakyCaptured, true, (max, rate) -> rate <= 0)
                ),
                null);

        Method method = DemoEndpoint.class.getDeclaredMethod("combinedLimit");
        JoinPoint jp = mockJoinPoint(method);
        List<RateLimit> rules = Arrays.asList(method.getAnnotation(MultiRateLimit.class).rules());

        executor.execute(jp, DemoEndpoint.class, method, rules);

        assertThat(tokenCaptured).hasSize(1);
        assertThat(slidingCaptured).hasSize(1);
        assertThat(leakyCaptured).hasSize(1);

        // 令牌桶保持历史 key 不变，滑窗和漏桶各自拼接算法与窗口/速率维度后缀，三者互不冲突
        String tokenKey = tokenCaptured.get(0).getKey();
        String slidingKey = slidingCaptured.get(0).getKey();
        String leakyKey = leakyCaptured.get(0).getKey();
        assertThat(tokenKey).isEqualTo("app:rate_limit:DemoEndpoint:combinedLimit");
        assertThat(slidingKey).isEqualTo("app:rate_limit:DemoEndpoint:combinedLimit:slidingWindow:60s");
        assertThat(leakyKey).isEqualTo("app:rate_limit:DemoEndpoint:combinedLimit:leakyBucket:3_10s");
        assertThat(List.of(tokenKey, slidingKey, leakyKey)).doesNotHaveDuplicates();
    }

    @Test
    void negativeMaxOrRateOnAnnotationShouldThrowIllegalArgumentException() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("k1");
        props.setMax(10);
        props.setRate(5);

        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("k1", (jp, ann, p) -> "app:neg"),
                Map.of(
                        TokenBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(TokenBucketRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), true),
                        SlidingWindowRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(SlidingWindowRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), true, (max, rate) -> max <= 0)
                ),
                null);

        Method negativeMaxMethod = DemoEndpoint.class.getDeclaredMethod("negativeMaxSlidingWindow");
        assertThatThrownBy(() -> executor.execute(
                mockJoinPoint(negativeMaxMethod), DemoEndpoint.class, negativeMaxMethod,
                List.of(negativeMaxMethod.getAnnotation(RateLimit.class))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("负数");

        Method negativeRateMethod = DemoEndpoint.class.getDeclaredMethod("negativeRateTokenBucket");
        assertThatThrownBy(() -> executor.execute(
                mockJoinPoint(negativeRateMethod), DemoEndpoint.class, negativeRateMethod,
                List.of(negativeRateMethod.getAnnotation(RateLimit.class))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("负数");
    }

    @Test
    void unknownAlgorithmShouldThrowNoSuchBeanDefinitionExceptionBeforeIsNotControlled() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("k1");
        props.setMax(0);
        props.setRate(0);

        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("k1", (jp, ann, p) -> "app:typo"),
                Map.of(TokenBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(TokenBucketRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), true)),
                null);

        Method method = DemoEndpoint.class.getDeclaredMethod("typoAlgorithmWithZeroLimits");
        assertThatThrownBy(() -> executor.execute(
                mockJoinPoint(method), DemoEndpoint.class, method, List.of(method.getAnnotation(RateLimit.class))))
                .isInstanceOf(NoSuchBeanDefinitionException.class)
                .hasMessageContaining("slidingWindw");
    }

    @Test
    void customAlgorithmOverridingIsNotControlledShouldControlSkippingBehavior() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("k1");
        props.setMax(0);
        props.setRate(0);

        List<RateLimitContext> customCaptured = new ArrayList<>();
        // 自定义算法仅按 windowSeconds 限流，即使 max=0 且 rate=0 也不跳过
        RateLimitAlgorithm alwaysActiveCustom = recordingAlgorithm("customWindow", customCaptured, true, (max, rate) -> false);
        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("k1", (jp, ann, p) -> "app:custom"),
                Map.of("customWindow", alwaysActiveCustom),
                null);

        Method method = DemoEndpoint.class.getDeclaredMethod("customAlgorithmWithZeroMaxAndRate");
        executor.execute(mockJoinPoint(method), DemoEndpoint.class, method, List.of(method.getAnnotation(RateLimit.class)));

        assertThat(customCaptured).hasSize(1);
        assertThat(customCaptured.get(0).getKey()).isEqualTo("app:custom:customWindow:15s");
        assertThat(customCaptured.get(0).getWindowSeconds()).isEqualTo(15);
    }

    @Test
    void blankGeneratedKeyShouldThrowIllegalArgumentException() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("blankKey");
        props.setMax(10);
        props.setRate(5);

        Method method = DemoEndpoint.class.getDeclaredMethod("fallbackToGlobal");
        List<RateLimit> rules = List.of(method.getAnnotation(RateLimit.class));

        for (String blankKey : new String[]{null, "", "   "}) {
            RateLimitExecutor executor = new RateLimitExecutor(
                    props,
                    null,
                    Map.of("blankKey", (jp, ann, p) -> blankKey),
                    Map.of(TokenBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(TokenBucketRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), true)),
                    null);
            assertThatThrownBy(() -> executor.execute(mockJoinPoint(method), DemoEndpoint.class, method, rules))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Key 不能为空");
        }
    }

    @Test
    void nonPositiveWindowSecondsShouldThrowIllegalArgumentException() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("k1");
        props.setMax(10);
        props.setRate(5);

        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("k1", (jp, ann, p) -> "app:win"),
                Map.of(
                        SlidingWindowRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(SlidingWindowRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), true, (max, rate) -> max <= 0),
                        LeakyBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(LeakyBucketRateLimitAlgorithm.ALGORITHM, new ArrayList<>(), true, (max, rate) -> rate <= 0)
                ),
                null);

        Method zeroWindowMethod = DemoEndpoint.class.getDeclaredMethod("zeroWindowSlidingWindow");
        assertThatThrownBy(() -> executor.execute(
                mockJoinPoint(zeroWindowMethod), DemoEndpoint.class, zeroWindowMethod,
                List.of(zeroWindowMethod.getAnnotation(RateLimit.class))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("windowSeconds");

        Method negativeWindowMethod = DemoEndpoint.class.getDeclaredMethod("negativeWindowLeakyBucket");
        assertThatThrownBy(() -> executor.execute(
                mockJoinPoint(negativeWindowMethod), DemoEndpoint.class, negativeWindowMethod,
                List.of(negativeWindowMethod.getAnnotation(RateLimit.class))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("windowSeconds");
    }

    @Test
    void multiRateLimitSameAlgorithmWithDifferentWindowOrRateShouldIsolateKeys() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyGenerator("sharedKey");
        props.setMax(0);
        props.setRate(0);

        List<RateLimitContext> slidingCaptured = new ArrayList<>();
        List<RateLimitContext> leakyCaptured = new ArrayList<>();
        RateLimitExecutor executor = new RateLimitExecutor(
                props,
                null,
                Map.of("sharedKey", (jp, ann, p) -> "app:rate_limit:DemoEndpoint:sameAlgorithmMultiRules"),
                Map.of(
                        SlidingWindowRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(SlidingWindowRateLimitAlgorithm.ALGORITHM, slidingCaptured, true, (max, rate) -> max <= 0),
                        LeakyBucketRateLimitAlgorithm.ALGORITHM, recordingAlgorithm(LeakyBucketRateLimitAlgorithm.ALGORITHM, leakyCaptured, true, (max, rate) -> rate <= 0)
                ),
                null);

        Method method = DemoEndpoint.class.getDeclaredMethod("sameAlgorithmMultiRules");
        List<RateLimit> rules = Arrays.asList(method.getAnnotation(MultiRateLimit.class).rules());
        executor.execute(mockJoinPoint(method), DemoEndpoint.class, method, rules);

        assertThat(slidingCaptured).extracting(RateLimitContext::getKey).containsExactly(
                "app:rate_limit:DemoEndpoint:sameAlgorithmMultiRules:slidingWindow:10s",
                "app:rate_limit:DemoEndpoint:sameAlgorithmMultiRules:slidingWindow:60s"
        );
        assertThat(leakyCaptured).extracting(RateLimitContext::getKey).containsExactly(
                "app:rate_limit:DemoEndpoint:sameAlgorithmMultiRules:leakyBucket:3_10s",
                "app:rate_limit:DemoEndpoint:sameAlgorithmMultiRules:leakyBucket:10_10s",
                "app:rate_limit:DemoEndpoint:sameAlgorithmMultiRules:leakyBucket:3_60s"
        );
    }

    private RateLimitAlgorithm recordingAlgorithm(String name, List<RateLimitContext> captured, boolean result) {
        return recordingAlgorithm(name, captured, result, null);
    }

    private RateLimitAlgorithm recordingAlgorithm(String name, List<RateLimitContext> captured, boolean result,
            BiPredicate<Integer, Integer> notControlledPredicate) {
        return new RateLimitAlgorithm() {
            @Override
            public String getAlgorithm() {
                return name;
            }

            @Override
            public boolean isNotControlled(int max, int rate) {
                if (notControlledPredicate != null) {
                    return notControlledPredicate.test(max, rate);
                }
                return RateLimitAlgorithm.super.isNotControlled(max, rate);
            }

            @Override
            public boolean tryAcquire(RateLimitContext context) {
                captured.add(context);
                return result;
            }
        };
    }

    private JoinPoint mockJoinPoint(Method method, Object... args) {
        JoinPoint jp = mock(JoinPoint.class);
        MethodSignature sig = mock(MethodSignature.class);
        when(jp.getSignature()).thenReturn(sig);
        when(jp.getArgs()).thenReturn(args);
        when(sig.getMethod()).thenReturn(method);
        when(sig.getDeclaringType()).thenReturn(DemoEndpoint.class);
        when(sig.getName()).thenReturn(method.getName());
        return jp;
    }

    static class DemoEndpoint {

        @RateLimit
        public void fallbackToGlobal() {
        }

        @MultiRateLimit(rules = {
                @RateLimit(max = 10, rate = 0),
                @RateLimit(algorithm = SlidingWindowRateLimitAlgorithm.ALGORITHM, max = 10, windowSeconds = 30),
                @RateLimit(algorithm = LeakyBucketRateLimitAlgorithm.ALGORITHM, rate = 5, windowSeconds = 10)
        })
        public void multiRules() {
        }

        @RateLimit(max = 5, rate = 2, condition = "#vip == false")
        public void conditionalLimit(boolean vip) {
        }

        @MultiRateLimit(rules = {
                @RateLimit(algorithm = TokenBucketRateLimitAlgorithm.ALGORITHM, max = 10, rate = 5),
                @RateLimit(algorithm = SlidingWindowRateLimitAlgorithm.ALGORITHM, max = 20, windowSeconds = 60),
                @RateLimit(algorithm = LeakyBucketRateLimitAlgorithm.ALGORITHM, rate = 3, windowSeconds = 10)
        })
        public void combinedLimit() {
        }

        @RateLimit(algorithm = SlidingWindowRateLimitAlgorithm.ALGORITHM, max = -1, windowSeconds = 10)
        public void negativeMaxSlidingWindow() {
        }

        @RateLimit(max = 10, rate = -2)
        public void negativeRateTokenBucket() {
        }

        @RateLimit(algorithm = "slidingWindw", max = 0, rate = 0)
        public void typoAlgorithmWithZeroLimits() {
        }

        @RateLimit(algorithm = "customWindow", max = 0, rate = 0, windowSeconds = 15)
        public void customAlgorithmWithZeroMaxAndRate() {
        }

        @RateLimit(algorithm = SlidingWindowRateLimitAlgorithm.ALGORITHM, max = 10, windowSeconds = 0)
        public void zeroWindowSlidingWindow() {
        }

        @RateLimit(algorithm = LeakyBucketRateLimitAlgorithm.ALGORITHM, rate = 5, windowSeconds = -5)
        public void negativeWindowLeakyBucket() {
        }

        @MultiRateLimit(rules = {
                @RateLimit(algorithm = SlidingWindowRateLimitAlgorithm.ALGORITHM, max = 5, windowSeconds = 10),
                @RateLimit(algorithm = SlidingWindowRateLimitAlgorithm.ALGORITHM, max = 20, windowSeconds = 60),
                @RateLimit(algorithm = LeakyBucketRateLimitAlgorithm.ALGORITHM, rate = 3, windowSeconds = 10),
                @RateLimit(algorithm = LeakyBucketRateLimitAlgorithm.ALGORITHM, rate = 10, windowSeconds = 10),
                @RateLimit(algorithm = LeakyBucketRateLimitAlgorithm.ALGORITHM, rate = 3, windowSeconds = 60)
        })
        public void sameAlgorithmMultiRules() {
        }
    }
}
