package com.ddf.common.ids.service.service.impl.snowflake;

import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.util.Utils;
import com.google.common.base.Preconditions;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

/**
 * 基于 ZooKeeper 持久顺序节点的默认 {@link WorkerIdAssigner} 适配器，
 * 实现 {@link DisposableBean} 以在容器销毁时安全释放已创建的 {@link SnowflakeZookeeperHolder} 资源。
 *
 * @author snowball
 * @version 1.0
 */
public class ZkWorkerIdAssigner implements WorkerIdAssigner, DisposableBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(ZkWorkerIdAssigner.class);

    private final IdsProperties idsProperties;
    private final List<SnowflakeZookeeperHolder> holders = new CopyOnWriteArrayList<>();

    public ZkWorkerIdAssigner(IdsProperties idsProperties) {
        this.idsProperties = Objects.requireNonNull(idsProperties, "idsProperties");
    }

    @Override
    public long assignWorkerId() {
        String ip = Utils.getIp();
        LOGGER.info("Assigning snowflake workerId via ZK, ip={}, zkAddress={}, port={}",
                ip, idsProperties.getZkAddress(), idsProperties.getPort());
        SnowflakeZookeeperHolder holder = createHolder(ip, idsProperties);
        boolean ok = holder.init();
        if (!ok) {
            holder.destroy();
            Preconditions.checkState(false, "Snowflake Id Gen ZK workerId initialization failed");
        }
        holders.add(holder);
        long workerId = holder.getWorkerID();
        LOGGER.info("START SUCCESS USE ZK WORKERID-{}", workerId);
        return workerId;
    }

    /**
     * 创建 {@link SnowflakeZookeeperHolder} 实例的扩展钩子（便于子类覆写或单元测试注入替身）。
     *
     * @param ip 当前节点 IP
     * @param idsProperties 发号服务配置属性
     * @return ZooKeeper 节点持有者实例
     */
    protected SnowflakeZookeeperHolder createHolder(String ip, IdsProperties idsProperties) {
        return new SnowflakeZookeeperHolder(ip, idsProperties);
    }

    @Override
    public void destroy() {
        for (SnowflakeZookeeperHolder holder : holders) {
            try {
                holder.destroy();
            } catch (Exception e) {
                LOGGER.warn("Destroy SnowflakeZookeeperHolder error", e);
            }
        }
        holders.clear();
    }
}
