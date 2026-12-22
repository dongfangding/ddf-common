# ddf-common-zookeeper

> 基于 Apache Curator 的 ZooKeeper 节点注册与存活监控模块。通过 `MonitorRegistryConfig` 自动创建临时节点、监听节点创建/变更/删除事件、可选定期上报心跳时间戳，并结合 `ddf-common-distributed-lock` 的 ZK 分布式锁执行集群级掉线巡检与 `NodeEventListener` 有序回调。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-zookeeper` 解决的是 **「微服务/长连接节点在 ZooKeeper 中的在线注册、心跳上报与掉线事件感知」** 问题。

| 场景        | 典型问题                          | 模块提供的能力                                                                 |
|-----------|-------------------------------|-------------------------------------------------------------------------|
| 实例上下线感知   | 节点异常宕机后需及时通知其他节点清理路由或资源       | 创建临时子节点（`CreateMode.EPHEMERAL`）+ `CuratorCache` 事件监听 + 定时巡检补偿       |
| 多监听器有序扩展  | 多个业务模块都需要响应节点上线/下线事件          | 实现 `NodeEventListener` SPI 并按 `getSort()` 升序依次回调                        |
| 心跳时间戳上报   | 需要确认节点存活及最近上报时间               | `use-default-time-stamp-upload: true` 每 10 秒自动更新临时节点时间戳，断连重建后自恢复   |
| 集群掉线巡检防重  | 多实例同时巡检历史掉线节点造成重复回调           | `MonitorRegistryConfig` 依赖 `zookeeperDistributedLock` 抢锁后执行 6 秒周期巡检    |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-zookeeper</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> **前置依赖**：`ZookeeperAutoConfiguration` 在构造 `MonitorRegistryConfig` 时需要注入 `@Qualifier("zookeeperDistributedLock") DistributedLock` Bean，请确保已同时启用 `ddf-common-distributed-lock` 的 Zookeeper 锁（`customizer.infra.distributed.lock.zookeeper.enable: true`）。

---

## 3. 最小化配置

配置类为 `com.ddf.boot.zookeeper.monitor.properties.MonitorProperties`，配置前缀为 **`customizer.infra.zookeeper.monitor`**：

```yaml
customizer:
  infra:
    distributed:
      lock:
        zookeeper:
          enable: true
          connect-string: "127.0.0.1:2181"
          root: "/distributed_lock"
    zookeeper:
      monitor:
        connect-address: "127.0.0.1:2181"      # ZK 连接地址（支持集群逗号分隔）
        session-timeout-ms: 60000              # Session 超时（毫秒），默认 60000
        connection-timeout-ms: 15000           # 连接超时（毫秒），默认 15000
        monitors:
          - monitor-path: "/app/nodes"         # 监控父路径（必须以 / 开头）
            monitor-host: "AUTO"               # 默认 AUTO：自动取本机 IP:server.port；也可指定自定义标识
            use-default-time-stamp-upload: true # 是否每 10 秒上报当前时间戳到临时节点
```

---

## 4. 核心 API 使用指南

### 4.1 实现节点事件监听器（`NodeEventListener`）

注册一个或多个 `NodeEventListener` Spring Bean，`MonitorRegistryConfig` 会在节点创建、数据变更、删除（含定时巡检补偿）时按 `getSort()` 从小到大依次回调：

```java
@Component
@Slf4j
public class WsNodeOfflineListener implements NodeEventListener {

    @Override
    public int getSort() {
        return 10; // 值越小优先级越高，默认 Integer.MAX_VALUE
    }

    @Override
    public void nodeCreate(CuratorFramework client, String path, ChildData oldData, ChildData data) {
        log.info("监控节点上线: {}", path);
    }

    @Override
    public void nodeChange(CuratorFramework client, String path, ChildData oldData, ChildData data) {
        log.debug("监控节点数据更新: {}", path);
    }

    @Override
    public void nodeDeleted(CuratorFramework client, String path, ChildData oldData, ChildData data) {
        log.warn("检测到节点下线，执行路由清理: {}", path);
    }
}
```

---

## 5. 与其他模块协作

| 模块                            | 协作方式                                                                             |
|-------------------------------|----------------------------------------------------------------------------------|
| `ddf-common-distributed-lock` | 必需协作：提供 `zookeeperDistributedLock` Bean，供 `MonitorRegistryConfig` 做集群掉线巡检互斥 |
| `ddf-common-websocket`        | 通过 `NodeEventListener` 感知集群 WebSocket 服务节点下线并清理离线路由键                         |
| `ddf-common-core`             | 提供 `EnvironmentHelper` 获取当前服务端口用于 `AUTO` 节点路径拼接                              |

---

## 6. FAQ

**Q1：本模块会向 Spring 容器注册通用的 `CuratorFramework` Bean 吗？**  
不会。`ZookeeperAutoConfiguration` 仅注册 `MonitorRegistryConfig`，其内部的 `CuratorFramework` 实例在 `afterPropertiesSet` 中初始化、在 `@PreDestroy` 中关闭。如果业务需要直接使用 `CuratorFramework` 操作任意节点，请自行声明 Bean 或在 `NodeEventListener` 回调参数中使用传入的 `client`。

**Q2：`monitor-host: AUTO` 会生成什么路径？**  
当 `monitor-path: /app/nodes` 且 `monitor-host: AUTO` 时，临时子节点路径自动拼接为 `/app/nodes/<localIp>:<server.port>`。

---

## 7. 参考

- 源码：`ZookeeperAutoConfiguration.java`、`monitor/config/MonitorRegistryConfig.java`
- 源码：`monitor/properties/MonitorProperties.java`、`monitor/properties/MonitorNode.java`、`listener/NodeEventListener.java`
- Apache Curator 文档：https://curator.apache.org/
