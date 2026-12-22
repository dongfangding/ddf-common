package com.ddf.boot.common.core.id;

import cn.hutool.core.lang.Snowflake;
import cn.hutool.core.util.IdUtil;
import com.ddf.boot.common.core.config.GlobalProperties;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 本地雪花发号器（深模块）：动态读取节点 {@code workerId}/{@code dataCenterId} 配置生成有序唯一标识，
 * 天然支持 {@code @RefreshScope} 动态更新与纯内存单元测试。
 *
 * @author snowball
 * @version 1.0
 */
public class LocalIdGenerator {

    private static final long DEFAULT_WORKER_ID = 1L;
    private static final long DEFAULT_DATA_CENTER_ID = 1L;

    private final LongSupplier workerIdSupplier;
    private final LongSupplier dataCenterIdSupplier;

    /**
     * 基于 {@link GlobalProperties} 构造发号器，动态读取节点坐标以支持配置热刷新。
     *
     * @param globalProperties 全局配置属性
     */
    public LocalIdGenerator(GlobalProperties globalProperties) {
        Objects.requireNonNull(globalProperties, "globalProperties");
        this.workerIdSupplier = globalProperties::getSnowflakeWorkerId;
        this.dataCenterIdSupplier = globalProperties::getSnowflakeDataCenterId;
    }

    /**
     * 使用固定节点坐标构造发号器（适用于非 Spring 环境或单元测试）。
     *
     * @param workerId 工作节点 ID
     * @param dataCenterId 数据中心 ID
     */
    public LocalIdGenerator(long workerId, long dataCenterId) {
        this.workerIdSupplier = () -> workerId;
        this.dataCenterIdSupplier = () -> dataCenterId;
    }

    /**
     * 生成 long 格式本地雪花 ID。
     */
    public long nextLongId() {
        long workerId = workerIdSupplier.getAsLong();
        long dataCenterId = dataCenterIdSupplier.getAsLong();
        Snowflake snowflake = IdUtil.getSnowflake(workerId, dataCenterId);
        return snowflake.nextId();
    }

    /**
     * 生成字符串格式本地雪花 ID。
     */
    public String nextStrId() {
        return Long.toString(nextLongId());
    }

    /**
     * 在本地雪花 ID 基础上拼接 32 位十六进制 UUID，适合高碰撞敏感度场景。
     */
    public String nextUniqueId() {
        return nextStrId() + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 默认无容器回退实例（workerId=1, dataCenterId=1）。
     */
    public static LocalIdGenerator defaultInstance() {
        return new LocalIdGenerator(DEFAULT_WORKER_ID, DEFAULT_DATA_CENTER_ID);
    }
}
