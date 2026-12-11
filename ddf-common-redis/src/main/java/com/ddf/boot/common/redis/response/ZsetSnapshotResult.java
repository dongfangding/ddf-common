package com.ddf.boot.common.redis.response;

import java.io.Serializable;
import lombok.Data;

/**
 * zset+hash 业务快照读取结果：score 与业务快照合体返回。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Data
public class ZsetSnapshotResult implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 业务标识，与 zset member / hash field 一一对应
     */
    private String member;

    /**
     * 业务时间分值（zset score），member 不存在时为 null
     */
    private Double score;

    /**
     * 业务快照 JSON 字符串（业务方自定义，自存自解析），不存在时为 null
     */
    private String snapshotJson;
}
