package com.ddf.boot.common.redis.response;

import java.io.Serializable;

import lombok.Data;

/**
 * zset 近 N 日汇总响应。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Data
public class ZsetRecentDaysAggregateResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 近 N 日汇总分数。
     */
    private Long totalScore = 0L;

    /**
     * 实际参与汇总的消费日数量。
     */
    private Integer actualDayCount = 0;
}
