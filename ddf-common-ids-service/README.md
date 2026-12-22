# ddf-common-ids-service

> Distributed ID generation service module. Inspired by Meituan Leaf, providing both **Snowflake** and
> **Database Double-Buffer Segment** modes, with batch allocation, composite IDs, Snowflake decoding,
> and pluggable `WorkerIdAssigner` and `IDGen` extension points.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-ids-service` solves **"globally unique, high-throughput, extensible ID generation in distributed systems"**.

| Scenario             | Typical Problem                                        | What This Module Provides                                                 |
|----------------------|--------------------------------------------------------|---------------------------------------------------------------------------|
| Distributed PKs      | Sharded databases cannot rely on auto-increment IDs    | Lock-free 64-bit trend-increasing Snowflake IDs                           |
| Order / serial IDs   | Need strictly increasing, readable IDs per business    | DB segment mode (double-buffer async preload isolated by `biz_tag`)       |
| Bulk imports/writes  | Per-record ID generation creates overhead              | `getSnowflakeIds` / `getSegmentIds` (up to `10,000` per batch)            |
| Hybrid IDs           | Need both a Snowflake ID and a business sequence ID    | `getMultiId` / `getMultiIds` composite API                                |
| Ops diagnostics      | Need to inspect timestamp/node or segment buffer state | `decodeSnowflakeId` + `getSegmentCache` / `getDb`                         |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-ids-service</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

Key transitive dependencies:

- `ddf-common-core`
- `org.mybatis:mybatis` (reads/updates `leaf_alloc` using the application's Spring `DataSource`)
- Apache Curator (`curator-framework`, `curator-client`, `curator-recipes`, used by the default `ZkWorkerIdAssigner`)

---

## 3. Minimum Configuration

All properties live under **`customizer.infra.ids`** (`IdsProperties`):

```yaml
customizer:
  infra:
    ids:
      name: customizer.infra.ids         # ZK persistent path & local workerId cache prefix
      begin-timestamp: 1609430400000     # Snowflake epoch timestamp in ms (default 2021-01-01 00:00:00)
      zk-address: localhost:2181         # ZooKeeper address (supports cluster list)
      port: 2181                         # Instance identifier port (for distinguishing pseudo-cluster nodes)
      snowflake-enable: true             # Enable Snowflake mode (default false)
      segment-enable: true               # Enable DB segment mode (default false)
```

> When `segment-enable: true`, the module reuses the application's Spring `DataSource` and reads/updates the `leaf_alloc` table (`biz_tag`, `max_id`, `step`, `fill_Length`, `description`, `update_time`).

---

## 4. Core API Guide

### 4.1 Snowflake Generation & Decoding

```java
@Autowired
private IdsApi idsApi;

// Single Snowflake ID
String id = idsApi.getSnowflakeId();

// Batch Snowflake IDs (max 10,000 per call)
List<String> ids = idsApi.getSnowflakeIds(100);

// Decode timestamp, workerId, and sequence from a Snowflake ID
DecodeSnowflakeIdData decoded = idsApi.decodeSnowflakeId(id);
```

### 4.2 Segment Mode, Composite IDs & Diagnostics

```java
// Single segment ID (key maps to biz_tag in leaf_alloc)
String orderSeq = idsApi.getSegmentId("order");

// Batch segment IDs (max 10,000 per call)
List<String> orderSeqs = idsApi.getSegmentIds("order", 100);

// Fetch segment ID + Snowflake ID together
IdsMultiData multiId = idsApi.getMultiId("order");
IdsMultiListData multiIds = idsApi.getMultiIds("order", 50);

// Diagnostics: inspect in-memory segment buffers and DB allocations
Map<String, SegmentBufferView> cache = idsApi.getSegmentCache();
List<LeafAlloc> dbAllocs = idsApi.getDb();
```

> Calling a disabled generator fails fast with `BusinessException` (`IDS_009` when Snowflake is disabled, `IDS_005` when Segment is disabled).

### 4.3 Snowflake Bit Layout

```text
| 1-bit sign | 41-bit timestamp delta | 10-bit workerId | 12-bit sequence |
|     0      |        41 bits         |     10 bits     |     12 bits     |
```

- **Sign bit (1 bit)**: always `0` (positive values)
- **Timestamp delta (41 bits)**: milliseconds since `begin-timestamp` (~69 years)
- **Worker ID (10 bits)**: range `0 ~ 1023` (up to 1,024 nodes), assigned by `WorkerIdAssigner`
- **Sequence (12 bits)**: up to `4,096` IDs per millisecond per worker

---

## 5. Advanced Usage / Extension Points

### 5.1 Custom `WorkerIdAssigner` (Remove ZooKeeper Coupling)

By default, `ZkWorkerIdAssigner` is registered when `snowflake-enable: true`. Register your own `WorkerIdAssigner` bean to source node IDs from Kubernetes StatefulSets, a database, or a static configuration:

```java
@Component
public class StaticWorkerIdAssigner implements WorkerIdAssigner {

    @Override
    public long assignWorkerId() {
        // Return a workerId in [0, 1023]
        return 1L;
    }
}
```

### 5.2 Custom `IDGen` Strategy (Routed by `IdGenRegistry`)

Implement `IDGen` and register it as a Spring bean; `IdGenRegistry` collects key-based implementations via `supportsKey()` and routes requests via `supports(String key)`:

```java
@Component
public class CustomPrefixIDGen implements IDGen {

    @Override
    public boolean supportsKey() {
        return true; // true for key-based generators; false for keyless generators like Snowflake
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

### 5.3 Explicit Spring Lifecycle Management

`IdsServiceAutoConfiguration` manages generator lifecycles explicitly: `SegmentIDGenImpl` uses `initMethod = "init", destroyMethod = "destroy"` (gracefully shutting down background buffer-refresh threads on exit) and `SnowflakeIDGenImpl` uses `initMethod = "init"`.

---

## 6. Interplay with Other Modules

| Module                          | How They Cooperate                                                               |
|---------------------------------|----------------------------------------------------------------------------------|
| `ddf-common-core`               | Provides core utilities and exception support                                    |
| `ddf-common-data-mysql-starter` | Provides the Spring `DataSource` consumed by `IDAllocDaoImpl` in segment mode    |
| `ddf-common-api`                | Supplies `BusinessException`                                                     |

---

## 7. FAQ

**Q1: How does Snowflake handle clock rollback?**  
Rollbacks within 5 ms wait briefly for the clock to catch up; rollbacks exceeding 5 ms throw `BusinessException` (`CLOCK_BACK`) to prevent duplicate IDs.

**Q2: Why do segment IDs skip numbers after an application restart?**  
Segment mode prefetches ranges of size `leaf_alloc.step` into memory double-buffers. Unconsumed numbers in memory are discarded on restart — an expected trade-off for high throughput.

**Q3: How should I choose between Snowflake and Segment mode?**  
Choose **Snowflake** for maximum throughput with zero DB write load; choose **Segment** when you need strictly monotonic sequences, configurable step sizes, or zero-padded lengths (`fill_Length`).

**Q4: What is the maximum batch size per call?**  
`getSnowflakeIds`, `getSegmentIds`, and `getMultiIds` all enforce a maximum of `10,000` IDs per call.

---

## 8. References

- Source: `api/IdsApi.java`, `api/impl/IdsApiImpl.java`, `config/IdsServiceAutoConfiguration.java`, `config/properties/IdsProperties.java`
- Source: `service/IDGen.java`, `service/IdGenRegistry.java`, `service/impl/snowflake/WorkerIdAssigner.java`, `service/impl/snowflake/SnowflakeIDGenImpl.java`, `service/impl/segment/SegmentIDGenImpl.java`
- Meituan Leaf architecture: https://tech.meituan.com/2017/04/21/mt-leaf.html
