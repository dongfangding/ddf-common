# CLAUDE.md

## 模块简介

提供 ID 生成服务，支持雪花算法和号段模式两种方案。

## 核心类

| 类路径                                                                    | 功能           |
|------------------------------------------------------------------------|--------------|
| `com.ddf.common.ids.service.api.IdsApi`                                | ID 生成 API 接口 |
| `com.ddf.common.ids.service.service.IDGen`                             | ID 生成器顶层接口   |
| `com.ddf.common.ids.service.service.IdGenRegistry`                     | ID 生成策略注册表   |
| `com.ddf.common.ids.service.service.impl.snowflake.SnowflakeIDGenImpl` | 雪花算法实现       |
| `com.ddf.common.ids.service.service.impl.segment.SegmentIDGenImpl`     | 号段模式实现       |
| `com.ddf.common.ids.service.config.properties.IdsProperties`           | 配置属性         |

## 使用说明

### 1. 雪花算法

```java
@Autowired
private IdsApi idsApi;

// 获取单个 ID
String id = idsApi.getSnowflakeId();

// 批量获取 ID（单次上限 10,000）
List<String> ids = idsApi.getSnowflakeIds(100);

// 解析雪花 ID（提取原始时间戳、workerId 与序列号）
DecodeSnowflakeIdData decoded = idsApi.decodeSnowflakeId(id);
```

### 2. 号段模式与组合 ID

```java
// 获取单个号段 ID（biz_tag 对应 leaf_alloc 表中的 biz_tag）
String id = idsApi.getSegmentId("order");

// 批量获取号段 ID（单次上限 10,000）
List<String> ids = idsApi.getSegmentIds("order", 100);

// 同时获取号段 ID + 雪花 ID 组合
IdsMultiData multiId = idsApi.getMultiId("order");
IdsMultiListData multiIds = idsApi.getMultiIds("order", 100);

// 诊断接口：查看内存号段缓存与 DB 号段表配置
Map<String, SegmentBufferView> cache = idsApi.getSegmentCache();
List<LeafAlloc> dbAllocs = idsApi.getDb();
```

## 扩展点

### 自定义 ID 生成器

接入方实现 `IDGen` 接口并注册 Bean，即被 `IdGenRegistry` 收集用于按 key 分发：

```java
@Component
public class MyIDGen implements IDGen {

    @Override
    public boolean supportsKey() {
        return true;   // key-based 实现返回 true；雪花等 keyless 实现返回 false
    }

    @Override
    public boolean supports(String key) {
        return supportsKey();  // 按需覆盖以按 biz_tag 前缀精确路由
    }

    @Override
    public Result get(String key) {
        // 按 key 生成单个 ID
    }

    @Override
    public ResultList list(String key, int number) {
        // 按 key 批量生成 ID
    }

    @Override
    public boolean init() {
        return true;
    }
}
```

`IDGen` 接口提供 `supportsKey()` 与 `default boolean supports(String key)`：key-based（号段/Leaf/Tinyid）返回 true，雪花返回 false。`IdGenRegistry` 构造时按 `supportsKey()` 收集候选，分发时按 `supports(key)` 路由（无匹配策略时抛出 `BusinessException(IdsErrorCodeEnum.KEY_NOT_EXISTS)`）。注册表提供 `get(key)` / `list(key, number)` / `find(Class)` 方法。

## 配置说明

配置前缀统一为 `customizer.infra.ids`（对应 `IdsProperties`）：

```yaml
customizer:
  infra:
    ids:
      name: customizer.infra.ids       # ZK 持久节点与本地 workerID 缓存前缀名
      begin-timestamp: 1609430400000   # 雪花起始时间戳（毫秒，默认 2021-01-01 00:00:00）
      zk-address: localhost:2181       # ZooKeeper 连接地址（支持集群）
      port: 2181                       # 实例标识端口（伪集群区分节点，不用于实际连接）
      snowflake-enable: true           # 是否启用雪花模式（默认 false）
      segment-enable: true             # 是否启用号段模式（默认 false，复用应用 Spring DataSource）
```

> 号段模式复用 Spring 容器内的 `DataSource`，业务 `biz_tag`、`max_id`、`step`、`fill_Length` 维护在数据库 `leaf_alloc` 表中，无需单独配置数据源或步长属性。

## 算法对比

| 特性   | 雪花算法      | 号段模式 |
|------|-----------|------|
| 有序性  | 趋势递增      | 严格递增 |
| 依赖   | ZooKeeper | 数据库  |
| 性能   | 高         | 高    |
| 适用场景 | 高并发、分布式   | 中高并发 |

## 雪花算法原理

```
| 1 位符号位 | 41 位时间戳 | 10 位工作节点 workerId | 12 位序列号 |
|    0     |   41 位     |        10 位          |   12 位    |
```

- 符号位：固定为 `0`，保证生成正数
- 时间戳（41 位）：相对 `begin-timestamp` 的毫秒差，约可使用 69 年
- 工作节点 `workerId`（10 位）：取值范围 `0 ~ 1023`（最多 1024 个节点），由 `WorkerIdAssigner`（默认 `ZkWorkerIdAssigner`）分配
- 序列号（12 位）：每毫秒最多生成 4096 个 ID

## 注意事项

1. **ZK 配置**：雪花算法依赖 ZooKeeper，开启 `snowflake-enable: true` 时必须配置正确的 `zk-address`
2. **时钟回拨**：如果检测到时钟回拨超过 5ms，会抛出 `BusinessException(CLOCK_BACK)`
3. **数据库连接**：开启 `segment-enable: true` 时需确保 Spring 容器中存在可用 `DataSource` 且 `leaf_alloc` 表已初始化
4. **批量上限与 ID 浪费**：单次批量取号上限为 `10,000`；号段模式每次按 `leaf_alloc.step` 预取，应用重启可能导致剩余号段跳过
