# ddf-common-log4j-bom

> Optional lightweight BOM (`packaging=pom`) for switching an entire Spring Boot application to Log4j2. It declares `<dependencyManagement>` overrides on `org.springframework.boot:spring-boot-starter` (excluding `spring-boot-starter-logging`) and on ShardingSphere 5.4.0's `shardingsphere-jdbc-core` (transitionally excluding `shardingsphere-logging-core`, which hard-depends on `logback-classic` and casts `LoggerContext` in its SPI), eliminating per-dependency `<exclusion>` boilerplate while keeping atomic `ddf-common-*` modules log-implementation-neutral for Logback consumers.

English · [简体中文](./README.zh-CN.md)

---

## Quick Start

Import `ddf-common-log4j-bom` **before** `ddf-common-dependency` / `spring-boot-dependencies` in your application's (or parent POM's) `<dependencyManagement>`, and add `ddf-common-log4j` (or `ddf-common-starter-web` / `ddf-common-starter-default`) to `<dependencies>`:

```xml
<dependencyManagement>
    <dependencies>
        <!-- Must appear BEFORE ddf-common-dependency / spring-boot-dependencies -->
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

For full design rationale, `spring-boot-starter-parent` usage, Logback opt-out instructions, `maven-enforcer-plugin` guardrails, and verification commands, see [`ddf-common-log4j/README.md`](../ddf-common-log4j/README.md).
