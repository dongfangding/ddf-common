# CLAUDE.md

## 模块简介

ShardingSphere 5.4.0 集成模块，基于 `shardingsphere-jdbc-core` 提供 Spring Boot 3.x 分库分表数据源自动装配与后缀字段分片算法。

## 核心类

| 类路径                                                                   | 功能                                                                                    |
|-----------------------------------------------------------------------|---------------------------------------------------------------------------------------|
| `com.ddf.boot.common.sharding.config.ShardingAutoConfiguration`       | 在 `DataSourceAutoConfiguration` 之前装配 `ModeConfiguration` 与 `ShardingSphereDataSource` |
| `com.ddf.boot.common.sharding.prop.SpringBootPropertiesConfiguration` | ShardingSphere 配置属性（前缀 `spring.shardingsphere`，含 `mode` 与 `props`）                    |
| `com.ddf.boot.common.sharding.config.SuffixFieldShardingAlgorithm`    | 自定义后缀字段分片算法实现                                                                         |
| `com.ddf.boot.common.sharding.rule.LocalRulesCondition`               | 判断是否存在本地规则配置的条件类                                                                      |

## 配置（前缀 `spring.shardingsphere`）

```yaml
spring:
  shardingsphere:
    mode:
      type: Standalone
    props:
      sql-show: true
```

## 注意事项

1. **版本管理**：ShardingSphere 版本在 `ddf-common-parent` 中通过 `sharding-jdbc.version`（当前 `5.4.0`）统一管理。
2. **Log4j2 兼容边界**：ShardingSphere 5.4.0 的 `shardingsphere-logging-core` 硬绑定 `logback-classic` 且 SPI 会强转 `LoggerContext`。导入 `ddf-common-log4j-bom` 后会自动排除 `shardingsphere-logging-core`；该场景下请使用编程式 `ShardingAutoConfiguration` / `ShardingSphereDataSourceFactory`，不可走 `jdbc:shardingsphere:*.yaml`（升级至 `5.5.1+` 可解除该限制）。
3. **跨分片查询**：避免无分片键全量扫描。
