# CLAUDE.md

## 模块简介

基于 Apache Curator 的 ZooKeeper 节点注册与存活监控模块。自动创建临时节点、监听节点生命周期事件、定时上报心跳时间戳，并结合 `zookeeperDistributedLock` 做集群级掉线巡检与 `NodeEventListener` 有序回调。

## 核心类

| 类路径                                                           | 功能                                                                |
|---------------------------------------------------------------|-------------------------------------------------------------------|
| `com.ddf.boot.zookeeper.ZookeeperAutoConfiguration`           | 自动注册 `MonitorRegistryConfig`（注入 `zookeeperDistributedLock`）       |
| `com.ddf.boot.zookeeper.monitor.config.MonitorRegistryConfig` | Curator 客户端生命周期、临时节点注册、`CuratorCache` 监听、定时上报（10s）与定时巡检（6s）       |
| `com.ddf.boot.zookeeper.monitor.properties.MonitorProperties` | 监控配置属性（前缀 `customizer.infra.zookeeper.monitor`）                   |
| `com.ddf.boot.zookeeper.monitor.properties.MonitorNode`       | 单个监控节点定义（`monitorHost`、`monitorPath`、`useDefaultTimeStampUpload`） |
| `com.ddf.boot.zookeeper.listener.NodeEventListener`           | 节点创建/变更/删除有序回调接口（`getSort()` 越小越先执行）                              |

## 配置（前缀 `customizer.infra.zookeeper.monitor`）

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
        connect-address: "127.0.0.1:2181"
        session-timeout-ms: 60000
        connection-timeout-ms: 15000
        monitors:
          - monitor-path: "/app/nodes"
            monitor-host: "AUTO"
            use-default-time-stamp-upload: true
```

## 注意事项

1. **前置依赖**：必须同时启用 `ddf-common-distributed-lock` 的 ZK 锁以提供 `zookeeperDistributedLock` Bean。
2. **无全局 `CuratorFramework` Bean**：Curator 客户端由 `MonitorRegistryConfig` 内部持有并在 `@PreDestroy` 关闭。
3. **路径规范**：`monitor-path` 必须以 `/` 开头；`monitor-host: AUTO` 自动拼接 `<localIp>:<server.port>`。
