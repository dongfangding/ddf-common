# ddf-common-canal

> Canal `FlatMessage` business dispatcher module. Provides table-name routing via
> `CanalMessageDispatcher` and the `CanalMessageHandler<T>` SPI, deserializing `FlatMessage`
> `old`/`data` maps into typed entities via Fastjson2 with optional per-handler thread-pool isolation.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-canal` solves **"decoupled per-table routing and typed deserialization of Canal `FlatMessage` events"**.

| Scenario                     | Typical Problem                                        | What This Module Provides                                                                 |
|------------------------------|--------------------------------------------------------|-------------------------------------------------------------------------------------------|
| Multi-table decoupling       | Consumers grow large `if/else` table-name branches     | `CanalMessageDispatcher` collects all `CanalMessageHandler` beans and caches table routes |
| Typed entity deserialization | `FlatMessage` `old`/`data` entries are string maps     | Deserializes `old`/`data` into `List<T>` using `getEntityClass()`                         |
| Per-table executor isolation | One slow table blocks the shared MQ/Canal consumer     | Each `CanalMessageHandler` may return a dedicated `ThreadPoolExecutor` via `getExecutor()` |
| Control-message safety       | Heartbeat/TX messages have `table == null`             | Safely skips null table names without `NullPointerException`                              |

> **Scope note**: This module does **not** bundle a Canal TCP client or custom Spring Boot properties. Applications receive `com.alibaba.otter.canal.protocol.FlatMessage` (e.g. from RocketMQ, Kafka, or Canal Client) and invoke `canalMessageDispatcher.dispatch(flatMessage)`.

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-canal</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. Minimum Setup

No custom YAML configuration is required. Ensure `com.ddf.common.canal.CanalMessageDispatcher` is scanned/registered as a Spring bean and implement one or more `CanalMessageHandler<T>` beans.

---

## 4. Core API Guide

### 4.1 Implement a Table Handler (`CanalMessageHandler<T>`)

```java
@Component
public class UserCanalHandler implements CanalMessageHandler<User> {

    @Override
    public boolean match(String tableName) {
        // Exact match or sharded prefix match, e.g. tableName.startsWith("t_user_")
        return "t_user".equalsIgnoreCase(tableName);
    }

    @Override
    public Class<User> getEntityClass() {
        return User.class;
    }

    @Override
    public void handle(FlatMessage flatMessage, List<User> oldList, List<User> newList) {
        String type = flatMessage.getType(); // INSERT / UPDATE / DELETE
        if ("DELETE".equalsIgnoreCase(type)) {
            oldList.forEach(user -> cacheService.evictUser(user.getId()));
        } else {
            newList.forEach(user -> cacheService.refreshUser(user));
        }
    }

    @Override
    public ThreadPoolExecutor getExecutor() {
        // Return a custom executor for async isolation, or null for synchronous execution
        return userCanalExecutor;
    }
}
```

### 4.2 Dispatch Incoming `FlatMessage` Events

```java
@Component
@RequiredArgsConstructor
public class CanalMqConsumer {

    private final CanalMessageDispatcher canalMessageDispatcher;

    public void onMessage(String json) {
        FlatMessage flatMessage = JSON.parseObject(json, FlatMessage.class);
        canalMessageDispatcher.dispatch(flatMessage);
    }
}
```

---

## 5. Interplay with Other Modules

| Module                | How They Cooperate                                                        |
|-----------------------|---------------------------------------------------------------------------|
| `ddf-common-rocketmq` | Consumes Canal-published `FlatMessage` payloads and routes via dispatcher |
| `ddf-common-redis`    | Evicts or refreshes Redis entries on DB mutations                         |
| `ddf-common-es`       | Synchronizes DB mutations into Elasticsearch indices                      |

---

## 6. FAQ

**Q1: What if two handlers match the same `tableName`?**  
`CanalMessageDispatcher` caches the first matching handler per table name; keep `match(tableName)` predicates mutually exclusive.

**Q2: Must handlers be idempotent?**  
Yes. Upstream Canal or MQ consumers can redeliver messages on retries or rebalances.

**Q3: When does dispatch fall back to synchronous execution?**  
When `getExecutor()` returns `null`, or when the returned executor is already shut down or terminated.

---

## 7. References

- Source: `CanalMessageDispatcher.java`, `CanalMessageHandler.java`
- Alibaba Canal docs: https://github.com/alibaba/canal
