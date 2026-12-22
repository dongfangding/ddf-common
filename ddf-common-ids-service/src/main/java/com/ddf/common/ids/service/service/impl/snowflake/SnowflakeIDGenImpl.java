package com.ddf.common.ids.service.service.impl.snowflake;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.model.common.Result;
import com.ddf.common.ids.service.model.common.ResultList;
import com.ddf.common.ids.service.model.common.Status;
import com.ddf.common.ids.service.service.IDGen;
import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;
import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

/**
 * 雪花 ID 核心实现（深模块）：构造期零外部 IO，通过注入 {@link WorkerIdAssigner} 与 {@link Clock}
 * （默认 {@link DateUtils#CLOCK}）实现完全纯内存可测，初始化交由 Spring 生命周期管理。
 */
public class SnowflakeIDGenImpl implements IDGen, DisposableBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(SnowflakeIDGenImpl.class);

    private static final long WORKER_ID_BITS = 10L;
    private static final long MAX_WORKER_ID = ~(-1L << WORKER_ID_BITS);
    private static final long SEQUENCE_BITS = 12L;
    private static final long WORKER_ID_SHIFT = SEQUENCE_BITS;
    private static final long TIMESTAMP_LEFT_SHIFT = SEQUENCE_BITS + WORKER_ID_BITS;
    private static final long SEQUENCE_MASK = ~(-1L << SEQUENCE_BITS);

    private final long twepoch;
    private final WorkerIdAssigner workerIdAssigner;
    private final Clock clock;
    private final boolean ownsWorkerIdAssigner;

    private volatile long workerId;
    private volatile boolean initOK = false;
    private long sequence = 0L;
    private long lastTimestamp = -1L;

    /**
     * 使用默认 {@link ZkWorkerIdAssigner} 与全局时钟 {@link DateUtils#CLOCK} 构造雪花发号器
     * （本实例托管内部创建的 {@code ZkWorkerIdAssigner} 生命周期，调用前需显式执行 {@link #init()}）。
     *
     * @param idsProperties 发号服务配置属性
     */
    public SnowflakeIDGenImpl(IdsProperties idsProperties) {
        this(idsProperties, new ZkWorkerIdAssigner(idsProperties), DateUtils.CLOCK, true);
    }

    /**
     * 使用自定义 {@link WorkerIdAssigner} 与全局时钟 {@link DateUtils#CLOCK} 构造雪花发号器。
     *
     * @param idsProperties 发号服务配置属性
     * @param workerIdAssigner 工作节点 ID 分配器（生命周期由外部容器管理）
     */
    public SnowflakeIDGenImpl(IdsProperties idsProperties, WorkerIdAssigner workerIdAssigner) {
        this(idsProperties, workerIdAssigner, DateUtils.CLOCK, false);
    }

    /**
     * 使用自定义 {@link WorkerIdAssigner} 与 {@link Clock} 构造雪花发号器（适用于单元测试固定时钟与回拨验证）。
     *
     * @param idsProperties 发号服务配置属性
     * @param workerIdAssigner 工作节点 ID 分配器
     * @param clock 时钟实例
     */
    public SnowflakeIDGenImpl(IdsProperties idsProperties, WorkerIdAssigner workerIdAssigner, Clock clock) {
        this(idsProperties, workerIdAssigner, clock, false);
    }

    SnowflakeIDGenImpl(IdsProperties idsProperties, WorkerIdAssigner workerIdAssigner, Clock clock,
            boolean ownsWorkerIdAssigner) {
        Objects.requireNonNull(idsProperties, "idsProperties");
        this.twepoch = Objects.requireNonNull(idsProperties.getBeginTimestamp(), "ids.beginTimestamp 不能为空");
        this.workerIdAssigner = Objects.requireNonNull(workerIdAssigner, "workerIdAssigner");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ownsWorkerIdAssigner = ownsWorkerIdAssigner;
    }

    @Override
    public boolean supportsKey() {
        return false;
    }

    @Override
    public synchronized boolean init() {
        if (initOK) {
            return true;
        }
        Preconditions.checkArgument(timeGen() > twepoch, "Snowflake not support twepoch gt currentTime");
        long assigned = workerIdAssigner.assignWorkerId();
        Preconditions.checkArgument(assigned >= 0 && assigned <= MAX_WORKER_ID,
                "workerID must gte 0 and lte 1023");
        this.workerId = assigned;
        this.initOK = true;
        return true;
    }

    @Override
    public synchronized void destroy() {
        initOK = false;
        if (ownsWorkerIdAssigner && workerIdAssigner instanceof DisposableBean disposableBean) {
            try {
                disposableBean.destroy();
            } catch (Exception e) {
                LOGGER.warn("Destroy owned WorkerIdAssigner error", e);
            }
        }
    }

    @Override
    public synchronized Result get(String key) {
        if (!initOK) {
            throw new IllegalStateException("SnowflakeIDGenImpl is not initialized, call init() first");
        }
        long timestamp = timeGen();
        if (timestamp < lastTimestamp) {
            long offset = lastTimestamp - timestamp;
            if (offset <= 5) {
                try {
                    wait(offset << 1);
                    timestamp = timeGen();
                    if (timestamp < lastTimestamp) {
                        throw new BusinessException(IdsErrorCodeEnum.CLOCK_BACK_RETRY_FAILURE);
                    }
                } catch (InterruptedException e) {
                    LOGGER.error("wait interrupted");
                    Thread.currentThread().interrupt();
                    throw new BusinessException(IdsErrorCodeEnum.INTERRUPTED_EXCEPTION);
                }
            } else {
                throw new BusinessException(IdsErrorCodeEnum.CLOCK_BACK);
            }
        }
        if (lastTimestamp == timestamp) {
            sequence = (sequence + 1) & SEQUENCE_MASK;
            if (sequence == 0) {
                sequence = ThreadLocalRandom.current().nextInt(100);
                timestamp = tilNextMillis(lastTimestamp);
            }
        } else {
            sequence = ThreadLocalRandom.current().nextInt(100);
        }
        lastTimestamp = timestamp;
        long id = ((timestamp - twepoch) << TIMESTAMP_LEFT_SHIFT) | (workerId << WORKER_ID_SHIFT) | sequence;
        return new Result(String.valueOf(id), Status.SUCCESS);
    }

    @Override
    public ResultList list(String key, int length) {
        if (!initOK) {
            throw new IllegalStateException("SnowflakeIDGenImpl is not initialized, call init() first");
        }
        if (length <= 0) {
            throw new BusinessException(IdsErrorCodeEnum.BATCH_NUMBER_IS_VALID);
        }
        ResultList resultList = new ResultList();
        resultList.setStatus(Status.SUCCESS);
        resultList.setIdList(Lists.newArrayList());
        for (int i = 0; i < length; i++) {
            resultList.getIdList().add(get(key).getId());
        }
        return resultList;
    }

    protected long tilNextMillis(long lastTimestamp) {
        long timestamp = timeGen();
        while (timestamp <= lastTimestamp) {
            timestamp = timeGen();
        }
        return timestamp;
    }

    protected long timeGen() {
        return clock.millis();
    }

    public long getWorkerId() {
        return workerId;
    }
}
