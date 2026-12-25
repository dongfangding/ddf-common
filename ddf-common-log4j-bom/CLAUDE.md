# CLAUDE.md

## 模块简介

可选的 Log4j2 切换 BOM（纯 `pom` 模块，直接继承 `ddf-common-parent`，与 `ddf-common-dependency` 同级）。

在 `<dependencyManagement>` 中声明：

1. `org.springframework.boot:spring-boot-starter` 排除 `spring-boot-starter-logging`，消费方将其置于 `ddf-common-dependency` / `spring-boot-dependencies` 之前导入后，所有 `spring-boot-starter-*` 传递引入的 Logback 均被全局剔除。
2. `org.apache.shardingsphere:shardingsphere-jdbc-core`（5.4.0 过渡条目）排除 `shardingsphere-logging-core`（其硬依赖 `logback-classic` 且 `DefaultLoggingRuleConfigurationBuilder` SPI 会强转 `LoggerContext`；待升级 ShardingSphere 5.5.1+ 后可移除）。

## 约束

1. **保持纯净**：本模块直接继承 `ddf-common-parent`（**不得**继承聚合根 `ddf-common`，避免隐式带入整套 `ddf-common-dependency` / `spring-boot-dependencies`），且仅维护日志切换相关的 `<dependencyManagement>` 条目。
2. **发版可见**：本模块随公开集合发布到 Maven Central（不在 `excludeArtifacts` 中）。
3. **导入顺序**：消费方必须将 `ddf-common-log4j-bom` 声明在 `ddf-common-dependency` / `spring-boot-dependencies` 之前，否则会被后者的无排除声明覆盖。
