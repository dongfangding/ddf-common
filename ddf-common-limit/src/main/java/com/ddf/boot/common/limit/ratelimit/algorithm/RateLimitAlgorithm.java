package com.ddf.boot.common.limit.ratelimit.algorithm;

import com.ddf.boot.common.limit.ratelimit.config.RateLimitProperties;

/**
 * 限流算法策略接口（seam），接入方注册自定义算法 Bean 即可扩展。
 *
 * @author snowball
 * @version 1.0
 */
public interface RateLimitAlgorithm {

    /**
     * 算法标识，与 {@code @RateLimit} 注解的 {@code algorithm} 字段对应（也是 Bean 名称）。
     */
    String getAlgorithm();

    /**
     * 判断当前参数下该算法是否不启用限流（默认 {@code max <= 0 || rate <= 0} 时跳过限流）。
     * 各算法实现可按自身实际消费的参数覆写，例如滑动窗口仅依赖 {@code max}，漏桶仅依赖 {@code rate}。
     *
     * @param max  最大容量/窗口上限
     * @param rate 恢复/放行速率
     * @return {@code true} 表示不控制限流，跳过校验
     */
    default boolean isNotControlled(int max, int rate) {
        return max <= RateLimitProperties.NOT_CONTROL || rate <= RateLimitProperties.NOT_CONTROL;
    }

    /**
     * 尝试获取限流许可，返回 {@code false} 表示触发限流。
     *
     * @param context 不可变限流请求上下文
     * @return 允许放行返回 {@code true}，限流返回 {@code false}
     */
    boolean tryAcquire(RateLimitContext context);
}
