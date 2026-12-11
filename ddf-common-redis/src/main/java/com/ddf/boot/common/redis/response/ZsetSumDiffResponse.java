package com.ddf.boot.common.redis.response;

import java.io.Serializable;

import lombok.Data;

/**
 * 双 ZSET 汇总差值响应。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Data
public class ZsetSumDiffResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 第一个 ZSET 的总分。
     */
    private Long firstTotal;

    /**
     * 第二个 ZSET 的总分。
     */
    private Long secondTotal;

    /**
     * 差值（firstTotal - secondTotal）。
     */
    private Long diff;
}
