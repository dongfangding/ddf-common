# ddf-common-log4j

> 面向 Spring Boot 3 的 Log4j2 日志集成模块。聚合 `spring-boot-starter-log4j2` + `disruptor`，支持全异步日志、级别隔离、按天滚动，并提供 `ErrorInterceptorAppender` 将 `ERROR`/`FATAL` 日志桥接为 Spring `LogErrorEvent` 供告警模块消费。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-log4j` 解决的是 **"高性能异步日志输出"** 以及 **"在不耦合告警渠道的前提下将 `ERROR`/`FATAL` 日志转为 Spring 事件"** 问题。

| 场景       | 典型问题                                | 模块提供的能力                                                |
|----------|-------------------------------------|--------------------------------------------------------|
| 高并发日志    | 同步日志阻塞业务线程，吞吐量下降                    | `disruptor` + `AsyncLogger` 全异步打印，零锁竞争                 |
| 日志分级存储   | INFO / WARN / ERROR 混在一个文件，排查困难     | `ThresholdFilter` 按级别分流到独立文件                           |
| 链路追踪     | 日志中缺少用户标识和 Trace ID                 | 支持 `%X{user_id}`、`%X{trace_id}` 等 MDC 变量输出             |
| 错误日志告警桥接 | 异步线程/定时任务的 ERROR/FATAL 无法走 Web 异常拦截 | `ErrorInterceptorAppender` 发布 `LogErrorEvent` 并内置防递归保护 |
| 日志回滚     | 日志文件无限增长，磁盘被打满                      | `TimeBasedTriggeringPolicy` 按天滚动，保留 30 天               |

---

## 2. 依赖引入与全局日志切换方案

### 2.1 设计原则：为什么提供独立的 `ddf-common-log4j-bom`？

Spring Boot 几乎所有官方/第三方 Starter（`spring-boot-starter-web`、`cache`、`data-redis`、`actuator`、`jdbc`、`test` 等）都会传递依赖 `spring-boot-starter` → `spring-boot-starter-logging`（Logback）。在基础组件库中处理日志切换有三个常见陷阱：

1. **为什么不在每个 `ddf-common-*` 原子模块里排除 `spring-boot-starter-logging`？**
    - **治标不治本**：哪怕所有 `ddf-common-*` 模块都排除，只要业务工程自己再引入任意一个官方或第三方 Starter（如 `spring-boot-starter-actuator`、`spring-boot-starter-amqp`），Logback 仍会通过该 Starter 重新进入 classpath，与 `log4j-slf4j2-impl` 冲突报 `Multiple SLF4J providers`。
    - **阻断外部 Logback 用户**：只单引 `ddf-common-core`、`ddf-common-mvc` 且希望沿用 Spring Boot 默认 Logback 的外部用户会因此丢失 SLF4J 实现。
    - 因此，除本模块外，所有 `ddf-common-*` 原子模块均保持**日志实现中立**，只面向 `slf4j-api` 编程。
2. **为什么仅仅依赖 `ddf-common-log4j` 或 `ddf-common-starter-default` 还不够？**
    - 本模块虽然在自身依赖的 `spring-boot-starter` 和 `ddf-common-core` 上排除了 `spring-boot-starter-logging`，但在 Maven「最短路径优先」仲裁机制下，一旦业务工程通过 `ddf-common-starter-default`（路径深度 3）引入本模块，同时又在自己 `pom.xml` 直接声明了 `spring-boot-starter-actuator` / `spring-boot-starter-web`（到 `spring-boot-starter` 深度 2），后者会覆盖前者的排除，导致 Logback 重新复活。
3. **为什么不直接把 `<dependencyManagement>` 写在 `ddf-common-log4j/pom.xml` 里？**
    - Maven 不会将普通 `jar` 依赖的 `<dependencyManagement>` 传递给消费方；而若将 `packaging=jar` 的模块强行 `<type>pom</type><scope>import</scope>`，会隐式拉入聚合根 `ddf-common` 整条父链的数百条依赖管理并要求消费方重复声明两次同一坐标。
    - 独立的纯 POM 模块 **`ddf-common-log4j-bom`** 直接继承 `ddf-common-parent`（与 `ddf-common-dependency` 同级），内部**仅包含一条规则**：在 `<dependencyManagement>` 中为 `org.springframework.boot:spring-boot-starter` 排除 `spring-boot-starter-logging`，彻底零污染、一处配置全项目生效。

---

### 2.2 场景一：全项目使用 Log4j2（标准 BOM 导入模式，推荐）

在业务工程（或业务父 POM）的 `<dependencyManagement>` 中，将 `ddf-common-log4j-bom` 声明在 `ddf-common-dependency` / `spring-boot-dependencies` **之前**，再在 `<dependencies>` 中引入 `ddf-common-log4j`（或已包含本模块的 `ddf-common-starter-web` / `ddf-common-starter-default`）：

```xml
<dependencyManagement>
    <dependencies>
        <!-- 1. 必须置于 ddf-common-dependency / spring-boot-dependencies 之前：
                全局覆盖 spring-boot-starter，一次性排除所有 spring-boot-starter-* 传递的 Logback -->
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-log4j-bom</artifactId>
            <version>${ddf-common.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>

        <!-- 2. 主 BOM -->
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-dependency</artifactId>
            <version>${ddf-common.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <!-- 引入 Log4j2 模块（或直接引入 ddf-common-starter-web / ddf-common-starter-default） -->
    <dependency>
        <groupId>io.github.dongfangding</groupId>
        <artifactId>ddf-common-log4j</artifactId>
    </dependency>

    <!-- 后续无论再添加多少个 ddf-common-* 或官方/第三方 spring-boot-starter-*（包括 spring-boot-starter-test），
         均无需再手动写任何 <exclusion> -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-actuator</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-test</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

> **导入顺序务必注意**：`ddf-common-log4j-bom` 必须写在 `ddf-common-dependency`（及任何直接导入的 `spring-boot-dependencies`）**之前**。Maven 按首次声明优先解析 `<dependencyManagement>`，写反会导致排除失效。

---

### 2.3 场景二：业务工程继承 `spring-boot-starter-parent`

如果你的业务工程使用 `<parent>org.springframework.boot:spring-boot-starter-parent</parent>`，方式完全一致——只需在子 POM 的 `<dependencyManagement>` 中把 `ddf-common-log4j-bom` 放在 `ddf-common-dependency` 之前即可（Maven 中当前 POM 的 `<dependencyManagement>` import 优先级高于父 POM 的 `spring-boot-dependencies`）：

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.16</version>
    <relativePath/>
</parent>

<dependencyManagement>
    <dependencies>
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

---

### 2.4 场景三：希望继续使用 Spring Boot 默认 Logback（外部兼容方案）

- **单引原子模块**（如 `ddf-common-core`、`ddf-common-mvc`、`ddf-common-redis` 等）：**无需任何额外操作**，不导入 `ddf-common-log4j-bom`、不引入 `ddf-common-log4j`，直接沿用 Spring Boot 默认 Logback。
- **使用聚合 Starter**（`ddf-common-starter-web` / `ddf-common-starter-default`，其默认包含 `ddf-common-log4j`）：不导入 `ddf-common-log4j-bom`，仅需排除 `ddf-common-log4j` 并在需要时显式引入 `spring-boot-starter-logging` 即可单点切回 Logback：

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-starter-default</artifactId>
    <exclusions>
        <exclusion>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-log4j</artifactId>
        </exclusion>
    </exclusions>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-logging</artifactId>
</dependency>
```

---

### 2.5 编译期防回归护栏与依赖树核验（可选推荐）

1. **防范直接依赖 `logback-classic` 的第三方库**：`ddf-common-log4j-bom` 能自动拦截所有经由 `spring-boot-starter` 传入的 Logback；若项目还引入了绕过 `spring-boot-starter`、直接依赖 `ch.qos.logback:logback-classic` 的第三方库，建议在业务父 POM 中配置 `maven-enforcer-plugin` 在编译期直接拦截：

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-enforcer-plugin</artifactId>
    <executions>
        <execution>
            <id>ban-logback</id>
            <goals>
                <goal>enforce</goal>
            </goals>
            <configuration>
                <rules>
                    <bannedDependencies>
                        <excludes>
                            <exclude>org.springframework.boot:spring-boot-starter-logging</exclude>
                            <exclude>ch.qos.logback:logback-classic</exclude>
                        </excludes>
                    </bannedDependencies>
                </rules>
            </configuration>
        </execution>
    </executions>
</plugin>
```

2. **一键核验最终日志依赖树**：在业务工程根目录执行以下命令，确认结果中**只有 `spring-boot-starter-log4j2`（`log4j-slf4j2-impl` / `log4j-core` / `log4j-jul`）**，不存在 `spring-boot-starter-logging`、`logback-classic` 或 `log4j-to-slf4j`：

```bash
mvn dependency:tree -Dincludes=org.springframework.boot:spring-boot-starter-logging,ch.qos.logback,org.springframework.boot:spring-boot-starter-log4j2,org.apache.logging.log4j
```

---

## 3. 最小化配置

在业务工程的 `src/main/resources` 下创建 `log4j2.xml`（或 `log4j2-spring.xml`），完整参考见 `src/main/resources/log4j2_demo.xml`：

```xml
<Configuration status="warn" strict="true">
    <Properties>
        <Property name="LOG_BASE_DIR">/data/logs/myapp</Property>
        <Property name="CONSOLE_LOG_PATTERN">
            %clr{%d{yyyy-MM-dd HH:mm:ss.SSS}} %clr{[%t]} %clr{%-5p} %clr{%c(%L)} %clr{%m%n}
        </Property>
        <Property name="FILE_LOG_PATTERN">
            [%d{yyyy-MM-dd HH:mm:ss.SSS}] [%t] %-5p [%X{user_id}#%X{trace_id}] %c{1.} - %msg%n
        </Property>
    </Properties>

    <Appenders>
        <ErrorInterceptor name="ErrorInterceptor">
            <PatternLayout pattern="${sys:FILE_LOG_PATTERN}"/>
        </ErrorInterceptor>

        <Async name="AsyncError" includeLocation="false" shutdownTimeout="10000" blocking="false">
            <AppenderRef ref="ErrorInterceptor"/>
        </Async>

        <Console name="CONSOLE" target="SYSTEM_OUT">
            <PatternLayout pattern="${sys:CONSOLE_LOG_PATTERN}"/>
        </Console>

        <RollingRandomAccessFile name="INFO_FILE"
            fileName="${LOG_BASE_DIR}/app.log"
            filePattern="${LOG_BASE_DIR}/app-%d{yyyy-MM-dd}.log">
            <ThresholdFilter level="INFO" onMatch="ACCEPT" onMismatch="DENY"/>
            <PatternLayout pattern="${sys:FILE_LOG_PATTERN}"/>
            <Policies>
                <TimeBasedTriggeringPolicy modulate="true" interval="1"/>
            </Policies>
            <DefaultRolloverStrategy max="30"/>
        </RollingRandomAccessFile>
    </Appenders>

    <Loggers>
        <asyncRoot level="INFO" includeLocation="false">
            <AppenderRef ref="CONSOLE"/>
            <AppenderRef ref="INFO_FILE"/>
            <AppenderRef ref="AsyncError"/>
        </asyncRoot>
    </Loggers>
</Configuration>
```

### 开启全异步模式

在 JVM 启动参数中添加：

```bash
-Dlog4j2.contextSelector=org.apache.logging.log4j.core.async.AsyncLoggerContextSelector
```

或在 `application.yml` 中指定日志配置路径：

```yaml
logging:
  config: classpath:log4j2.xml
```

---

## 4. 核心能力说明

### 4.1 异步日志

引入 `disruptor` 依赖，配合 `asyncRoot` / `AsyncAppender` 实现全异步日志：

- 业务线程仅将日志事件写入 `RingBuffer`，不等待磁盘 I/O
- 后台专用线程负责批量刷盘

### 4.2 级别隔离

通过 `ThresholdFilter` 将不同级别日志分流：

| Appender     | 过滤级别     | 用途           |
|--------------|----------|--------------|
| `INFO_FILE`  | `INFO`+  | 全量日志，保留 30 天 |
| `WARN_FILE`  | `WARN`+  | 告警日志，快速定位问题  |
| `ERROR_FILE` | `ERROR`+ | 错误日志，故障排查    |

### 4.3 `ErrorInterceptorAppender`（`ERROR`/`FATAL` 日志事件桥接）

`com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender`（`@Plugin(name = "ErrorInterceptor")`）拦截 `ERROR` 及更高级别（含 `FATAL`）日志并向已激活的 Spring 容器发布 `LogErrorEvent`（`ddf-common-core`）：

- **与告警渠道解耦**：不依赖 Redis 或任何告警 SDK；当业务同时引入 `ddf-common-alarm` 时，`LogErrorNotify` 自动消费该事件并经统一 `AlarmDispatcher` 多渠道分发。
- **多层防递归保护**：
    - 在 `append` 执行期间同时设置 `PUBLISHING` `ThreadLocal` 与 Log4j2 `ThreadContext`（`ddf.alarm.dispatching=true`），阻断同步及 `<Async>`/`<asyncRoot>` 跨线程自激循环
    - 自动跳过包含 `"全局异常捕获到请求异常"` / `"全局异常捕获到告警异常"` 的日志（避免与 `CodeExceptionNotify` 重复告警）
    - 自动跳过 `ALARM_FILE`、`com.ddf.boot.common.alarm.*`、`com.ddf.boot.common.log4j.*` 的日志
- **启动期零开销与堆栈安全截断**：
    - Spring 容器未激活前直接短路返回，不执行消息/堆栈格式化或主机/应用名解析
    - 异常堆栈按 `16,384` 字符上限安全截断并追加提示，绝不拆分 UTF-16 代理对
    - Spring 容器激活后缓存 `applicationName`（含空值），避免每次错误日志重复查询容器

### 4.4 MDC 变量

```java
import org.slf4j.MDC;

MDC.put("user_id", userId);
MDC.put("trace_id", traceId);
try {
    log.info("Processing order {}", orderId);
} finally {
    MDC.clear();
}
```

---

## 5. 进阶用法 / 扩展点

### 5.1 按环境切换配置

```yaml
---
spring:
  config:
    activate:
      on-profile: dev
logging:
  config: classpath:log4j2-dev.xml
---
spring:
  config:
    activate:
      on-profile: prod
logging:
  config: classpath:log4j2-prod.xml
```

### 5.2 动态调整日志级别

通过 Actuator 端点动态修改（需引入 `ddf-common-governance-starter`）：

```bash
curl -X POST "http://localhost:8080/actuator/loggers/com.ddf.boot.common" \
  -H "Content-Type: application/json" \
  -d '{"configuredLevel": "DEBUG"}'
```

---

## 6. 与其他模块协作

| 模块                                                      | 协作方式                                                                                   |
|---------------------------------------------------------|----------------------------------------------------------------------------------------|
| `ddf-common-core`                                       | 提供 `LogErrorEvent`、`SpringContextHolder`、`EnvironmentHelper`                           |
| `ddf-common-alarm`                                      | `LogErrorNotify` 监听 `ErrorInterceptorAppender` 发布的 `LogErrorEvent`                     |
| `ddf-common-mvc`                                        | `UserContextUtil` 中的用户 ID 可通过 MDC 自动注入日志上下文                                            |
| `ddf-common-governance-starter`                         | Actuator 暴露 `/actuator/loggers` 端点，支持动态调整日志级别                                          |
| `ddf-common-log4j-bom`                                  | 可选纯 POM BOM；置于 `ddf-common-dependency` 前导入即可全局排除所有 `spring-boot-starter-*` 传递的 Logback |
| `ddf-common-starter-web` / `ddf-common-starter-default` | 默认包含本模块；若业务工程同时额外引入其他 `spring-boot-starter-*`，建议配合 `ddf-common-log4j-bom` 全局屏蔽 Logback |

---

## 7. FAQ

**Q1：引入后日志完全不输出或启动报 `Multiple SLF4J providers` 怎么办？**

1. 确认已在 `<dependencyManagement>` 中将 `ddf-common-log4j-bom` 放在 `ddf-common-dependency` / `spring-boot-dependencies` **之前**导入（或已手动排除所有引入的 `spring-boot-starter-logging`）
2. 运行 `mvn dependency:tree -Dincludes=org.springframework.boot:spring-boot-starter-logging,ch.qos.logback,org.apache.logging.log4j` 排查是否仍有第三方库直接传入 `logback-classic` 或 `log4j-to-slf4j`
3. 确认 `log4j2.xml` 放在 `src/main/resources` 目录下，并检查 `Configuration status="warn"` 是否有配置解析错误输出到控制台

**Q2：告警发送失败再次打印 `ERROR` 日志会引发死循环吗？**
不会。`ErrorInterceptorAppender` 与 `AlarmDispatcher` 均在 MDC / `ThreadContext` 中设置 `ddf.alarm.dispatching=true`（可跨 `<Async>`/`<asyncRoot>` 传递），且自动跳过 `com.ddf.boot.common.alarm.*` 与 `com.ddf.boot.common.log4j.*` 命名空间日志。

**Q3：Spring 容器启动前打印 ERROR 日志会报错或影响启动性能吗？**
不会。容器未激活时 `ErrorInterceptorAppender` 会直接短路返回，不执行堆栈格式化与主机/应用名查询，且 `ignoreExceptions=true` 确保拦截器内部任何异常都不会影响正常日志输出。

**Q4：是否可以与 Logback 共存？为什么加了一个官方 Starter 后 Logback 又冒出来了？**
不能共存，SLF4J 只能绑定一个日志实现。新增官方/第三方 `spring-boot-starter-*` 后 Logback 复活是因为 Maven 最短路径仲裁覆盖了深层传递的排除——按「2.2 / 2.3 节」导入 `ddf-common-log4j-bom` 即可彻底根治，无需逐个模块排除。

**Q5：`includeLocation="false"` 有什么影响？**
关闭位置信息（类名、行号）可显著提升异步日志吞吐量；仅在必须输出行号排查时开启。

---

## 8. 参考

- 参考配置：`src/main/resources/log4j2_demo.xml`
- 源码：`com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender`
- Log4j2 官方文档：https://logging.apache.org/log4j/2.x/manual/
- Disruptor 文档：https://lmax-exchange.github.io/disruptor/
