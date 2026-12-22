package com.ddf.boot.common.limit.ratelimit.handler;

import cn.hutool.core.collection.CollectionUtil;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.util.UserContextUtil;
import com.ddf.boot.common.limit.exception.LimitExceptionCode;
import com.ddf.boot.common.limit.ratelimit.algorithm.LeakyBucketRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitContext;
import com.ddf.boot.common.limit.ratelimit.algorithm.TokenBucketRateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.annotation.RateLimit;
import com.ddf.boot.common.limit.ratelimit.config.RateLimitProperties;
import com.ddf.boot.common.limit.ratelimit.event.RateLimitTriggeredEvent;
import com.ddf.boot.common.limit.ratelimit.extra.RateLimitPropertiesCollect;
import com.ddf.boot.common.limit.ratelimit.keygenerator.RateLimitKeyGenerator;
import com.ddf.boot.common.mvc.util.AopUtil;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.aspectj.lang.JoinPoint;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.StandardReflectionParameterNameDiscoverer;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.lang.Nullable;

/**
 * 限流执行器（深模块）：集中承担不可变配置快照构建、受限 SpEL 条件求值与缓存、
 * 多规则顺序校验、算法分发及触发事件发布，可脱离 Spring AOP 直接纯内存单测。
 *
 * @author snowball
 * @version 1.0
 */
@Slf4j
public class RateLimitExecutor {

    /**
     * 默认注册的限流执行器 Spring Bean 名称
     */
    public static final String BEAN_NAME = "rateLimitExecutor";

    private final RateLimitProperties rateLimitProperties;
    @Nullable
    private final ObjectProvider<RateLimitPropertiesCollect> rateLimitPropertiesCollect;
    private final Map<String, RateLimitKeyGenerator> keyGeneratorMap;
    private final Map<String, RateLimitAlgorithm> algorithmMap;
    @Nullable
    private final ApplicationEventPublisher applicationEventPublisher;

    private final StandardReflectionParameterNameDiscoverer discoverer =
            new StandardReflectionParameterNameDiscoverer();
    private final ExpressionParser parser = new SpelExpressionParser();
    private final Map<String, Expression> expressionCache = new ConcurrentHashMap<>();

    public RateLimitExecutor(RateLimitProperties rateLimitProperties,
            @Nullable ObjectProvider<RateLimitPropertiesCollect> rateLimitPropertiesCollect,
            Map<String, RateLimitKeyGenerator> keyGeneratorMap,
            Map<String, RateLimitAlgorithm> algorithmMap,
            @Nullable ApplicationEventPublisher applicationEventPublisher) {
        this.rateLimitProperties = Objects.requireNonNull(rateLimitProperties, "rateLimitProperties");
        this.rateLimitPropertiesCollect = rateLimitPropertiesCollect;
        this.keyGeneratorMap = keyGeneratorMap == null ? Collections.emptyMap() : keyGeneratorMap;
        this.algorithmMap = algorithmMap == null ? Collections.emptyMap() : algorithmMap;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    /**
     * 对一组限流规则依次执行校验；任一规则被限流时发布事件并抛出 {@link BusinessException}。
     */
    public void execute(JoinPoint joinPoint, Class<?> targetClass, Method targetMethod, List<RateLimit> rules) {
        if (CollectionUtil.isEmpty(rules)) {
            return;
        }
        RateLimitProperties snapshot = resolveSnapshot();
        String identityNo = StringUtils.defaultIfBlank(UserContextUtil.getUserId(), UserContextUtil.getImei());
        String[] paramNames = null;
        boolean paramNamesResolved = false;

        for (RateLimit annotation : rules) {
            String algorithm = StringUtils.isBlank(annotation.algorithm())
                    ? TokenBucketRateLimitAlgorithm.ALGORITHM : annotation.algorithm();
            RateLimitAlgorithm rateLimitAlgorithm = algorithmMap.get(algorithm);
            if (Objects.isNull(rateLimitAlgorithm)) {
                throw new NoSuchBeanDefinitionException("限流算法组件[%s]不存在".formatted(algorithm));
            }

            int max = annotation.max() == 0 ? snapshot.getMax() : annotation.max();
            int rate = annotation.rate() == 0 ? snapshot.getRate() : annotation.rate();
            if (max < 0 || rate < 0) {
                throw new IllegalArgumentException(
                        "限流参数不能为负数, algorithm = %s, max = %d, rate = %d".formatted(algorithm, max, rate));
            }
            int windowSeconds = annotation.windowSeconds();
            if (windowSeconds <= 0) {
                throw new IllegalArgumentException(
                        "限流窗口时间必须大于0, algorithm = %s, windowSeconds = %d".formatted(algorithm, windowSeconds));
            }

            if (rateLimitAlgorithm.isNotControlled(max, rate)) {
                continue;
            }
            if (StringUtils.isNotBlank(annotation.condition())) {
                if (!paramNamesResolved) {
                    paramNames = discoverer.getParameterNames(targetMethod);
                    paramNamesResolved = true;
                    if (paramNames == null) {
                        log.warn("方法[{}.{}]未能解析参数名（请确认编译期开启 -parameters），SpEL 限流条件将默认放行限流校验",
                                targetClass.getName(), targetMethod.getName());
                    }
                }
                if (!evaluateCondition(annotation.condition(), paramNames, joinPoint.getArgs())) {
                    continue;
                }
            }

            String keyGenerator = StringUtils.isBlank(annotation.keyGenerator())
                    ? snapshot.getKeyGenerator() : annotation.keyGenerator();
            if (!keyGeneratorMap.containsKey(keyGenerator)) {
                throw new NoSuchBeanDefinitionException("限流组件[%s]不存在".formatted(keyGenerator));
            }

            String rawKey = keyGeneratorMap.get(keyGenerator).generateKey(joinPoint, annotation, snapshot);
            if (StringUtils.isBlank(rawKey)) {
                throw new IllegalArgumentException(
                        "限流 Key 不能为空, keyGenerator = %s, algorithm = %s".formatted(keyGenerator, algorithm));
            }
            String key = resolveAlgorithmKey(rawKey, algorithm, rate, windowSeconds);
            RateLimitContext context = RateLimitContext.builder()
                    .key(key)
                    .max(max)
                    .rate(rate)
                    .windowSeconds(windowSeconds)
                    .build();

            if (!rateLimitAlgorithm.tryAcquire(context)) {
                log.error(
                        "接口【{}-{}-{}】超过限流算法{}预定流量，过滤请求，完整key规则为: {}, 对应参数{}, 记录日志>>>>>>>",
                        identityNo, targetClass.getName(), targetMethod.getName(), algorithm, key,
                        AopUtil.serializeParam(joinPoint));
                if (applicationEventPublisher != null) {
                    applicationEventPublisher.publishEvent(new RateLimitTriggeredEvent(this, key, algorithm));
                }
                throw new BusinessException(LimitExceptionCode.RATE_LIMIT);
            }
        }
    }

    private RateLimitProperties resolveSnapshot() {
        RateLimitProperties snapshot = new RateLimitProperties();
        snapshot.setCloudRefresh(rateLimitProperties.isCloudRefresh());
        if (rateLimitProperties.isCloudRefresh()) {
            RateLimitPropertiesCollect collect = rateLimitPropertiesCollect != null
                    ? rateLimitPropertiesCollect.getIfAvailable() : null;
            if (Objects.isNull(collect)) {
                throw new NoSuchBeanDefinitionException("当使用了cloudRefresh=true时， 请务必同时实现接口[%s]".formatted(
                        RateLimitPropertiesCollect.class.getName()));
            }
            collect.copyToProperties(snapshot);
        } else {
            snapshot.setKeyGenerator(rateLimitProperties.getKeyGenerator());
            snapshot.setMax(rateLimitProperties.getMax());
            snapshot.setRate(rateLimitProperties.getRate());
        }
        snapshot.check();
        return snapshot;
    }

    /**
     * 为不同限流算法及窗口/速率维度隔离 Redis Key，避免多算法组合或同算法多窗口/速率规则共用同一 Redis Key 互相覆写或触发 WRONGTYPE 冲突。
     * 令牌桶作为历史默认算法保持原 key 不变以保证平滑兼容。
     */
    private String resolveAlgorithmKey(String rawKey, String algorithm, int rate, int windowSeconds) {
        if (TokenBucketRateLimitAlgorithm.ALGORITHM.equals(algorithm)) {
            return rawKey;
        }
        String paramDimension = LeakyBucketRateLimitAlgorithm.ALGORITHM.equals(algorithm)
                ? rate + "_" + windowSeconds + "s"
                : windowSeconds + "s";
        String fullSuffix = ":" + algorithm + ":" + paramDimension;
        if (rawKey.endsWith(fullSuffix)) {
            return rawKey;
        }
        if (rawKey.endsWith(":" + algorithm)) {
            return rawKey + ":" + paramDimension;
        }
        return rawKey + fullSuffix;
    }

    private boolean evaluateCondition(String conditionExpr, @Nullable String[] paramNames, @Nullable Object[] args) {
        if (paramNames == null) {
            return true;
        }
        SimpleEvaluationContext context = SimpleEvaluationContext.forReadOnlyDataBinding().build();
        int count = Math.min(paramNames.length, args != null ? args.length : 0);
        for (int i = 0; i < count; i++) {
            context.setVariable(paramNames[i], args[i]);
        }
        Expression expression = expressionCache.computeIfAbsent(conditionExpr, parser::parseExpression);
        Object value = expression.getValue(context);
        return !(value instanceof Boolean bool) || bool;
    }
}
