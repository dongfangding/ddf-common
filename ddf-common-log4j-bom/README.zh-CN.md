# ddf-common-log4j-bom

> 可选的轻量级 Log4j2 切换 BOM（纯 `pom` 模块）。在 `<dependencyManagement>` 中全局覆盖 `org.springframework.boot:spring-boot-starter`（排除 `spring-boot-starter-logging`），并对 ShardingSphere 5.4.0 的 `shardingsphere-jdbc-core` 过渡排除 `shardingsphere-logging-core`（后者硬绑定了 `logback-classic` 且其 SPI 会强转 `LoggerContext`），让希望全项目使用 Log4j2 的业务工程**无需在每个 Starter 上手工写 `<exclusion>`**，同时保证 `ddf-common-*` 原子模块保持日志中立，不阻断仍希望使用默认 Logback 的外部用户。

[English](./README.md) · 简体中文

---

## 快速使用

在业务工程（或业务父 POM）的 `<dependencyManagement>` 中，将本 BOM 置于 `ddf-common-dependency` / `spring-boot-dependencies` **之前**导入，再在 `<dependencies>` 中引入 `ddf-common-log4j`（或 `ddf-common-starter-web` / `ddf-common-starter-default`）：

```xml
<dependencyManagement>
    <dependencies>
        <!-- 必须放在 ddf-common-dependency / spring-boot-dependencies 之前 -->
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-log4j-bom</artifactId>
            <version>${ddf-common.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-dependency</artifactId>
            <version>${ddf-common.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

详细原理、继承 `spring-boot-starter-parent` 时的配置方式、Logback 回退方案、`maven-enforcer-plugin` 防回归护栏及依赖树核验命令，请查阅 [`ddf-common-log4j/README.zh-CN.md`](../ddf-common-log4j/README.zh-CN.md)。
