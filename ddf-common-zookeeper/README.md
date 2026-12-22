# ddf-common-zookeeper

> Apache Curator–based ZooKeeper node registration and liveness monitoring module. Automatically
> registers ephemeral child nodes via `MonitorRegistryConfig`, watches create/change/delete events
> with `CuratorCache`, optionally uploads periodic heartbeat timestamps, and coordinates cluster-wide
> offline checks using `ddf-common-distributed-lock` before invoking ordered `NodeEventListener` callbacks.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-zookeeper` solves **"ephemeral node liveness registration, heartbeat reporting, and cluster offline detection on ZooKeeper"**.

| Scenario                          | Typical Problem                                        | What This Module Provides                                                                            |
|-----------------------------------|--------------------------------------------------------|------------------------------------------------------------------------------------------------------|
| Instance online/offline detection | Crashed instances leave stale routing/session entries  | Ephemeral nodes (`CreateMode.EPHEMERAL`) + `CuratorCache` watch + periodic offline sweep             |
| Ordered multi-listener hooks      | Multiple components need node lifecycle notifications  | Implement `NodeEventListener` beans ordered ascending by `getSort()`                                 |
| Heartbeat timestamp updates       | Need live timestamp signals and auto-recreation        | `use-default-time-stamp-upload: true` updates node timestamps every 10 s and recreates missing nodes |
| Cluster sweep deduplication       | Multiple nodes checking offline peers simultaneously   | `MonitorRegistryConfig` acquires `zookeeperDistributedLock` before running the 6 s check loop        |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-zookeeper</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> **Prerequisite**: `ZookeeperAutoConfiguration` injects `@Qualifier("zookeeperDistributedLock") DistributedLock` into `MonitorRegistryConfig`. Ensure Zookeeper distributed locking is enabled (`customizer.infra.distributed.lock.zookeeper.enable: true`).

---

## 3. Minimum Configuration

Properties bind to `com.ddf.boot.zookeeper.monitor.properties.MonitorProperties` under **`customizer.infra.zookeeper.monitor`**:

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
        connect-address: "127.0.0.1:2181"      # ZK address (comma-separated cluster supported)
        session-timeout-ms: 60000              # Session timeout in ms, default 60000
        connection-timeout-ms: 15000           # Connection timeout in ms, default 15000
        monitors:
          - monitor-path: "/app/nodes"         # Parent path to watch (must start with /)
            monitor-host: "AUTO"               # Default AUTO -> <localIp>:<server.port>
            use-default-time-stamp-upload: true # Upload timestamp every 10 s
```

---

## 4. Core API Guide

### 4.1 Implement `NodeEventListener`

Register one or more `NodeEventListener` Spring beans; `MonitorRegistryConfig` invokes them in ascending `getSort()` order:

```java
@Component
@Slf4j
public class WsNodeOfflineListener implements NodeEventListener {

    @Override
    public int getSort() {
        return 10; // Lower value = higher priority (default Integer.MAX_VALUE)
    }

    @Override
    public void nodeCreate(CuratorFramework client, String path, ChildData oldData, ChildData data) {
        log.info("Monitored node online: {}", path);
    }

    @Override
    public void nodeChange(CuratorFramework client, String path, ChildData oldData, ChildData data) {
        log.debug("Monitored node updated: {}", path);
    }

    @Override
    public void nodeDeleted(CuratorFramework client, String path, ChildData oldData, ChildData data) {
        log.warn("Detected node offline, cleaning up routes: {}", path);
    }
}
```

---

## 5. Interplay with Other Modules

| Module                        | How They Cooperate                                                                              |
|-------------------------------|-------------------------------------------------------------------------------------------------|
| `ddf-common-distributed-lock` | Required: supplies `zookeeperDistributedLock` for cluster-wide offline sweep coordination       |
| `ddf-common-websocket`        | Implements `NodeEventListener` to detect WebSocket node crashes and clear stale cluster routes  |
| `ddf-common-core`             | Supplies `EnvironmentHelper` to resolve the local server port for `AUTO` node paths             |

---

## 6. FAQ

**Q1: Does this module register a general-purpose `CuratorFramework` bean?**  
No. `ZookeeperAutoConfiguration` registers `MonitorRegistryConfig`, which manages its own internal `CuratorFramework` lifecycle (`afterPropertiesSet` / `@PreDestroy`). Access `client` inside `NodeEventListener` callbacks or declare your own bean if needed.

**Q2: What node path does `monitor-host: AUTO` create?**  
With `monitor-path: /app/nodes` and `monitor-host: AUTO`, the ephemeral child path resolves to `/app/nodes/<localIp>:<server.port>`.

---

## 7. References

- Source: `ZookeeperAutoConfiguration.java`, `monitor/config/MonitorRegistryConfig.java`
- Source: `monitor/properties/MonitorProperties.java`, `monitor/properties/MonitorNode.java`, `listener/NodeEventListener.java`
- Apache Curator docs: https://curator.apache.org/
