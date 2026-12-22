package com.ddf.boot.common.limit.ratelimit.handler;

import com.ddf.boot.common.limit.ratelimit.annotation.MultiRateLimit;
import com.ddf.boot.common.limit.ratelimit.annotation.RateLimit;
import com.ddf.boot.common.limit.ratelimit.annotation.RateLimitIgnore;
import com.ddf.boot.common.mvc.util.AopUtil;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * 限流 AOP 薄切面：仅负责切点解析、{@link RateLimitIgnore} 判定及注解提取，
 * 核心规则执行全部委派给 {@link RateLimitExecutor}。
 *
 * @author dongfang.ding
 * @version 1.0
 * @since 2021/02/24 11:58
 */
@Aspect
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@RequiredArgsConstructor
public class RateLimitAspect {

    public static final String BEAN_NAME = "rateLimitAspect";

    private final RateLimitExecutor rateLimitExecutor;

    @Pointcut(value = "@annotation(com.ddf.boot.common.limit.ratelimit.annotation.RateLimit)"
            + " || @within(com.ddf.boot.common.limit.ratelimit.annotation.RateLimit)"
            + " || @annotation(com.ddf.boot.common.limit.ratelimit.annotation.MultiRateLimit)")
    public void pointCut() {
    }

    @Before(value = "pointCut()")
    public void before(JoinPoint joinPoint) throws NoSuchMethodException {
        final Class<?> currentClass = joinPoint.getSignature().getDeclaringType();
        final MethodSignature currentMethod = (MethodSignature) joinPoint.getSignature();
        if (currentMethod.getMethod().isAnnotationPresent(RateLimitIgnore.class)) {
            log.info("忽略执行[{}]-[{}]的限流处理>>>>>>>>>>>>>>>>>>>>>>", currentClass.getName(),
                    currentMethod.getName());
            return;
        }
        final List<RateLimit> rules = resolveRules(joinPoint);
        if (rules.isEmpty()) {
            log.debug("[{}-{}]未开启限流>>>>>>>>>>>>>>>>>>>>>>", currentClass.getName(), currentMethod.getName());
            return;
        }
        rateLimitExecutor.execute(joinPoint, currentClass, currentMethod.getMethod(), rules);
    }

    private List<RateLimit> resolveRules(JoinPoint joinPoint) throws NoSuchMethodException {
        final MultiRateLimit multiRateLimit = AopUtil.getAnnotation(joinPoint, MultiRateLimit.class);
        if (Objects.nonNull(multiRateLimit)) {
            return Arrays.asList(multiRateLimit.rules());
        }
        final RateLimit annotation = AopUtil.getAnnotation(joinPoint, RateLimit.class);
        if (Objects.isNull(annotation)) {
            return Collections.emptyList();
        }
        return Collections.singletonList(annotation);
    }
}
