# ddf-common-ids-service

> 分布式 ID 生成服务模块。基于美团 Leaf 架构思想，同时提供 **雪花算法（Snowflake）** 与 **数据库号段双 Buffer 模式（Segment）**，支持批量取号、组合 ID、雪花 ID 反解，以及可插拔的 `WorkerIdAssigner` 与 `IDGen` 扩展点。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-ids-service` 解决的是 **「分布式系统下全局唯一、高性能、可扩展的主键发号」** 问题。

| 场景        | 典型问题                | 模块提供的能力                                           |
|-----------|---------------------|---------------------------------------------------|
| 分布式主键     | 分库分表无法依赖数据库自增主键     | 雪花算法无锁生成 64 位趋势递增 ID                              |
| 订单 / 流水号  | 需要可读、严格递增且按业务隔离的号段  | 数据库号段模式（双 Buffer 异步预加载，按 `biz_tag` 隔离）            |
| 批量导数 / 写入 | 逐个申请 ID 产生高频调用开销    | `getSnowflakeIds` / `getSegmentIds`（单次上限 10,000）  |
| 混合发号      | 同时需要趋势雪花 ID 与业务序列号  | `getMultiId` / `getMultiIds` 组合获取                 |
| 运维排障      | 需要反查雪花 ID 生成时间与机器节点 | `decodeSnowflakeId` + `getSegmentCache` / `getDb` |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-ids-service</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

主要传递依赖：

- `ddf-common-core`
- `org.mybatis:mybatis`（号段模式执行 `leaf_alloc` 表读写，复用应用自身的 Spring `DataSource`）
- Apache Curator（`curator-framework`、`curator-client`、`curator-recipes`，用于默认 `ZkWorkerIdAssigner`）

---

## 3. 最小化配置

配置前缀统一为 **`customizer.infra.ids`**（对应 `IdsProperties`）：

```yaml
customizer:
  infra:
    ids:
      name: customizer.infra.ids         # ZK 持久节点路径与本地 workerId 缓存前缀名
      begin-timestamp: 1609430400000     # 雪花起始时间戳（毫秒，默认 2021-01-01 00:00:00）
      zk-address: localhost:2181         # ZooKeeper 连接地址（支持集群）
      port: 2181                         # 实例标识端口（伪集群区分节点，不用于实际连接）
      snowflake-enable: true             # 是否启用雪花模式（默认 false）
      segment-enable: true               # 是否启用号段模式（默认 false）
```

> 开启 `segment-enable: true` 时，模块复用应用容器内的 Spring `DataSource`，并在数据库中维护 `leaf_alloc` 表（包含 `biz_tag`、`max_id`、`step`、`fill_Length`、`description`、`update_time` 等列）。

---

## 4. 核心 API 使用指南

### 4.1 雪花算法与 ID 反解

```java
@Autowired
private IdsApi idsApi;

// 生成单个雪花 ID
String id = idsApi.getSnowflakeId();

// 批量生成雪花 ID（单次上限 10,000）
List<String> ids = idsApi.getSnowflakeIds(100);

// 反解雪花 ID（提取时间戳、workerId 与序列号）
DecodeSnowflakeIdData decoded = idsApi.decodeSnowflakeId(id);
```

### 4.2 号段模式、组合 ID 与诊断

```java
// 获取单个号段 ID（key 对应 leaf_alloc 表中的 biz_tag）
String orderSeq = idsApi.getSegmentId("order");

// 批量获取号段 ID（单次上限 10,000）
List<String> orderSeqs = idsApi.getSegmentIds("order", 100);

// 同时获取号段 ID + 雪花 ID 组合
IdsMultiData multiId = idsApi.getMultiId("order");
IdsMultiListData multiIds = idsApi.getMultiIds("order", 50);

// 诊断：查看内存号段双 Buffer 缓存与数据库 leaf_alloc 表快照
Map<String, SegmentBufferView> cache = idsApi.getSegmentCache();
List<LeafAlloc> dbAllocs = idsApi.getDb();
```

> 未启用对应模式时调用接口会快速失败并抛出 `BusinessException`（雪花未开启 `IDS_009`，号段未开启 `IDS_005`）。

### 4.3 雪花算法位分配

```text
| 1 位符号位 | 41 位时间戳差值 | 10 位工作节点 workerId | 12 位序列号 |
|    0     |     41 位     |        10 位          |   12 位    |
```

- **符号位（1 位）**：固定为 `0`，保证正数
- **时间戳（41 位）**：当前时间相对 `begin-timestamp` 的毫秒差，约可使用 69 年
- **工作节点 `workerId`（10 位）**：取值范围 `0 ~ 1023`（最多 1024 个节点），由 `WorkerIdAssigner` 分配
- **序列号（12 位）**：同毫秒内最多生成 `4096` 个 ID

---

## 5. 进阶用法 / 扩展点

### 5.1 自定义 `WorkerIdAssigner`（摆脱 ZooKeeper 强依赖）

默认在 `snowflake-enable: true` 时注册 `ZkWorkerIdAssigner`。若应用运行在 Kubernetes StatefulSet、数据库或自研注册中心中，注册自定义 `WorkerIdAssigner` Bean 即可替换：

```java
@Component
public class StaticWorkerIdAssigner implements WorkerIdAssigner {

    @Override
    public long assignWorkerId() {
        // 返回 0 ~ 1023 之间的节点编号
        return 1L;
    }
}
```

### 5.2 自定义 `IDGen` 策略（由 `IdGenRegistry` 自动分发）

实现 `IDGen` 接口并注册为 Spring Bean，即可被 `IdGenRegistry` 自动收集，并按 `supports(String key)` 路由：

```java
@Component
public class CustomPrefixIDGen implements IDGen {

    @Override
    public boolean supportsKey() {
        return true; // key-based 实现返回 true；雪花等 keyless 实现返回 false
    }

    @Override
    public boolean supports(String key) {
        return key != null && key.startsWith("custom:");
    }

    @Override
    public Result get(String key) {
        return new Result(nextId(key), Status.SUCCESS);
    }

    @Override
    public ResultList list(String key, int number) {
        return new ResultList(nextIds(key, number), Status.SUCCESS);
    }

    @Override
    public boolean init() {
        return true;
    }
}
```

### 5.3 显式生命周期管理

`IdsServiceAutoConfiguration` 显式托管生成器生命周期：`SegmentIDGenImpl` 配置了 `initMethod = "init"` 与 `destroyMethod = "destroy"`（容器关闭时优雅释放后台号段更新线程池）；`SnowflakeIDGenImpl` 配置了 `initMethod = "init"`。

---

## 6. 与其他模块协作

| 模块                              | 协作方式                                                   |
|---------------------------------|--------------------------------------------------------|
| `ddf-common-core`               | 提供基础工具类与异常体系支撑                                         |
| `ddf-common-data-mysql-starter` | 开启号段模式时提供 Spring `DataSource` 供 `IDAllocDaoImpl` 访问数据库 |
| `ddf-common-api`                | 提供统一业务异常 `BusinessException`                           |

---

## 7. FAQ

**Q1：雪花算法出现时钟回拨怎么处理？**  
回拨不超过 5ms 时会短暂等待追平；若超过 5ms 将抛出 `BusinessException`（`CLOCK_BACK`），避免产生重复 ID。

**Q2：号段模式应用重启后为什么 ID 有跳跃？**  
号段模式按 `leaf_alloc.step` 预先批量加载到内存双 Buffer 中。应用重启时内存中未消费完的号段会被丢弃，属于高性能换取连续性的正常行为。

**Q3：两种模式如何选型？**  
需要极高吞吐、无数据库写入压力选 **雪花算法**；需要严格单调递增、可控步长与可读长度（支持 `fill_Length` 补零）选 **号段模式**。

**Q4：单次批量取号最大支持多少？**  
`getSnowflakeIds`、`getSegmentIds`、`getMultiIds` 单次批量上限均为 `10,000`，超限将抛出参数异常。

---

## 8. 参考

- 源码：`api/IdsApi.java`、`api/impl/IdsApiImpl.java`、`config/IdsServiceAutoConfiguration.java`、`config/properties/IdsProperties.java`
- 源码：`service/IDGen.java`、`service/IdGenRegistry.java`、`service/impl/snowflake/WorkerIdAssigner.java`、`service/impl/snowflake/SnowflakeIDGenImpl.java`、`service/impl/segment/SegmentIDGenImpl.java`
- 美团 Leaf 设计原理：https://tech.meituan.com/2017/04/21/mt-leaf.html
