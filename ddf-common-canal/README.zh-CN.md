# ddf-common-canal

> Canal `FlatMessage` 业务分发模块。提供按表名路由的 `CanalMessageDispatcher` 与业务处理器 SPI `CanalMessageHandler<T>`，自动将 Canal 推送的 `FlatMessage`（变更前后字段 Map）经 Fastjson2 反序列化为强类型业务实体，并支持按业务指定独立线程池异步消费。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-canal` 解决的是 **「收到 Canal 推送的 `FlatMessage` 后，如何按表名解耦分发到不同业务处理器并避免单表慢消费阻塞全局」** 问题。

| 场景        | 典型问题                                                  | 模块提供的能力                                                            |
|-----------|-------------------------------------------------------|--------------------------------------------------------------------|
| 多表监听解耦    | 消费者入口堆砌大量 `if/else` 判断表名                              | `CanalMessageDispatcher` 自动扫描全部 `CanalMessageHandler` Bean 并缓存表名路由 |
| 强类型反序列化   | `FlatMessage` 的 `old`/`data` 均为 `Map<String, String>` | 自动按 `getEntityClass()` 将变更前后数据转为强类型 `List<T>`                      |
| 业务线程池隔离   | 慢表处理阻塞同一 MQ/Canal 消费线程                                | 每个 `CanalMessageHandler` 可通过 `getExecutor()` 返回独立线程池               |
| 心跳/事务消息容错 | `table == null` 的控制消息引发 NPE                           | `findHandler` 显式判空并安全跳过                                            |

> **模块边界**：本模块不包含 Canal Server TCP 客户端连接器，也**无自定义 Spring Boot 配置属性**；业务工程通常通过 RocketMQ / Kafka / Canal Client 接收到 `com.alibaba.otter.canal.protocol.FlatMessage` 后，调用 `canalMessageDispatcher.dispatch(flatMessage)` 进行分发。

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-canal</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. 最小化接入

本模块无独立 YAML 配置项，直接确保 `com.ddf.common.canal.CanalMessageDispatcher` 处于 Spring 组件扫描范围内（或通过 `@Bean` 注册），再实现 `CanalMessageHandler<T>` 即可。

---

## 4. 核心 API 使用指南

### 4.1 实现表处理器（`CanalMessageHandler<T>`）

```java
@Component
public class UserCanalHandler implements CanalMessageHandler<User> {

    @Override
    public boolean match(String tableName) {
        // 支持精确匹配或分表前缀匹配，如 tableName.startsWith("t_user_")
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
        // 返回自定义线程池可异步隔离执行；返回 null 或线程池已关闭时将在当前线程同步执行
        return userCanalExecutor;
    }
}
```

### 4.2 在消息消费入口调用 `CanalMessageDispatcher`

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

## 5. 与其他模块协作

| 模块                    | 协作方式                                      |
|-----------------------|-------------------------------------------|
| `ddf-common-rocketmq` | 配合 Canal Server 投递至 RocketMQ 的场景作为消费端分发入口 |
| `ddf-common-redis`    | 数据变更后清理或刷新 Redis 缓存                       |
| `ddf-common-es`       | 数据变更后同步更新 Elasticsearch 文档                |

---

## 6. FAQ

**Q1：如果同一张表被多个 `CanalMessageHandler#match` 命中会怎样？**  
`CanalMessageDispatcher` 按首次命中原则缓存 `tableName -> CanalMessageHandler`，因此应确保不同 Handler 的 `match(tableName)` 规则互斥。

**Q2：消费端需要保证幂等吗？**  
必须。上游 Canal / MQ 在重平衡或网络抖动时可能重投同一 binlog 消息，业务 `handle` 需保证幂等。

**Q3：为什么 `getExecutor()` 返回非空线程池时有时仍同步执行？**  
为防止线程池已关闭导致任务丢失，当 `executor == null || executor.isShutdown() || executor.isTerminated()` 时会自动回退为同步执行。

---

## 7. 参考

- 源码：`CanalMessageDispatcher.java`、`CanalMessageHandler.java`
- Alibaba Canal 文档：https://github.com/alibaba/canal
