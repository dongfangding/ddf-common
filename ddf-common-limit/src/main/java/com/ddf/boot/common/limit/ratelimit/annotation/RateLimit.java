package com.ddf.boot.common.limit.ratelimit.annotation;

import com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitAlgorithm;
import com.ddf.boot.common.limit.ratelimit.keygenerator.RateLimitKeyGenerator;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;


/**
 * <p>限流标记</p >
 *
 * @author dongfang.ding
 * @version 1.0
 * @since 2021/02/24 11:56
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {

    /**
     * 令牌桶的key生成规则, 主要是区分限流key的粒度问题， 如方法级别， 用户的方法级别，甚至是热点参数级别
     *
     * @see RateLimitKeyGenerator
     */
    String keyGenerator() default "";

    /**
     * 条件表达式， 更可能的场景是该接口不限流，但是满足某些特定参数或者场景之后触发限流, 仅支持Spel表达式
     */
    String condition() default "";

    /**
     * 限流的最大令牌桶数量
     */
    int max() default 0;

    /**
     * 令牌桶恢复速率或漏桶放行速率（单位：秒）
     */
    int rate() default 0;

    /**
     * 滑动窗口或漏桶统计时间窗口（单位：秒，默认 1 秒）
     */
    int windowSeconds() default 1;

    /**
     * 限流算法 bean name，默认令牌桶（支持 tokenBucket / slidingWindow / leakyBucket 及自定义实现）
     *
     * @see RateLimitAlgorithm
     */
    String algorithm() default "";
}
