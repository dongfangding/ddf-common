package com.ddf.boot.common.redis.response;

import java.io.Serializable;
import java.util.List;
import lombok.Data;

/**
 * zset+hash 业务快照分页读取结果：总成员数 + 当前页成员快照列表。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Data
public class ZsetSnapshotPageResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * zset 总成员数
     */
    private Long totalElements;

    /**
     * 当前页成员快照列表（按 score 倒序）
     */
    private List<ZsetSnapshotResult> list;
}
