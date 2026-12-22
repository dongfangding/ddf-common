package com.ddf.boot.common.limit.ratelimit.algorithm;

import lombok.Builder;
import lombok.Value;

/**
 * 不可变限流请求上下文，屏蔽令牌桶、滑动窗口、漏桶等不同算法的参数差异。
 *
 * @author snowball
 * @version 1.0
 */
@Value
@Builder
public class RateLimitContext {

    /**
     * 限流目标 Key
     */
    String key;

    /**
     * 令牌桶容量或滑动窗口最大访问次数
     */
    int max;

    /**
     * 令牌恢复速率或漏桶放行速率
     */
    int rate;

    /**
     * 滑动窗口或漏桶统计时间窗口（单位：秒，默认 1）
     */
    @Builder.Default
    int windowSeconds = 1;
}
