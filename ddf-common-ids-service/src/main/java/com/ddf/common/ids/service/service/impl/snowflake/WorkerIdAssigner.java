package com.ddf.common.ids.service.service.impl.snowflake;

/**
 * 雪花算法节点 WorkerId 分配 seam（生产默认基于 ZooKeeper，测试可直接注入固定实现）。
 *
 * @author snowball
 * @version 1.0
 */
@FunctionalInterface
public interface WorkerIdAssigner {

    /**
     * 分配当前节点的 workerId（范围 [0, 1023]）。
     */
    long assignWorkerId();
}
