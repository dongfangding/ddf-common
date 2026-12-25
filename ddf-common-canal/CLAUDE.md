# CLAUDE.md

## 模块简介

Canal `FlatMessage` 业务分发模块（仅包含分发器与处理器 SPI，不包含 Canal Server TCP 客户端，无自定义 `@ConfigurationProperties`）。

## 核心类

| 类路径                                           | 功能                                                               |
|-----------------------------------------------|------------------------------------------------------------------|
| `com.ddf.common.canal.CanalMessageDispatcher` | 按表名路由并缓存 `CanalMessageHandler`，将 `FlatMessage` 反序列化为实体列表并同步/异步分发 |
| `com.ddf.common.canal.CanalMessageHandler`    | 表级业务处理接口（`match`、`getEntityClass`、`handle`、`getExecutor`）        |

## 使用说明

上游（如 RocketMQ / Kafka / Canal Client）收到 `com.alibaba.otter.canal.protocol.FlatMessage` 后，调用 `canalMessageDispatcher.dispatch(flatMessage)` 即可路由到匹配的 `CanalMessageHandler<T>` Bean。

```java
@Component
public class UserCanalHandler implements CanalMessageHandler<User> {
    @Override
    public boolean match(String tableName) {
        return "t_user".equalsIgnoreCase(tableName);
    }

    @Override
    public Class<User> getEntityClass() {
        return User.class;
    }

    @Override
    public void handle(FlatMessage flatMessage, List<User> oldList, List<User> newList) {
        // 根据 flatMessage.getType() 处理 INSERT / UPDATE / DELETE
    }
}
```

## 注意事项

1. **无独立 YAML 配置**：本模块不连接 Canal Server，无需配置 `ddf.canal.*` 等属性。
2. **空表名安全**：`flatMessage.getTable() == null`（如心跳或事务控制消息）会自动跳过。
3. **线程池兜底**：`getExecutor()` 返回 `null` 或线程池已关闭时自动在当前线程同步执行。
