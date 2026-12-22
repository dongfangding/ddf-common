# ddf-common-log4j

> 面向 Spring Boot 3 的 Log4j2 日志集成模块。聚合 `spring-boot-starter-log4j2` + `disruptor`，支持全异步日志、级别隔离、按天滚动，并提供 `ErrorInterceptorAppender` 将 `ERROR`/`FATAL` 日志桥接为 Spring `LogErrorEvent` 供告警模块消费。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-log4j` 解决的是 **"高性能异步日志输出"** 以及 **"在不耦合告警渠道的前提下将 `ERROR`/`FATAL` 日志转为 Spring 事件"** 问题。

| 场景       | 典型问题                            | 模块提供的能力                                           |
|----------|---------------------------------|---------------------------------------------------|
| 高并发日志    | 同步日志阻塞业务线程，吞吐量下降                | `disruptor` + `AsyncLogger` 全异步打印，零锁竞争            |
| 日志分级存储   | INFO / WARN / ERROR 混在一个文件，排查困难 | `ThresholdFilter` 按级别分流到独立文件                      |
| 链路追踪     | 日志中缺少用户标识和 Trace ID             | 支持 `%X{user_id}`、`%X{trace_id}` 等 MDC 变量输出        |
| 错误日志告警桥接 | 异步线程/定时任务的 ERROR/FATAL 无法走 Web 异常拦截 | `ErrorInterceptorAppender` 发布 `LogErrorEvent` 并内置防递归保护 |
| 日志回滚     | 日志文件无限增长，磁盘被打满                  | `TimeBasedTriggeringPolicy` 按天滚动，保留 30 天          |

---

## 2. 依赖引入

直接依赖本模块：

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-log4j</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> 本模块已在传递依赖中排除 `spring-boot-starter-logging`（Logback）。

若业务直接依赖 `spring-boot-starter-web`，需排除默认日志：

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
    <exclusions>
        <exclusion>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-logging</artifactId>
        </exclusion>
    </exclusions>
</dependency>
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

| Appender     | 过滤级别     | 用途          |
|--------------|----------|-------------|
| `INFO_FILE`  | `INFO`+  | 全量日志，保留 30 天 |
| `WARN_FILE`  | `WARN`+  | 告警日志，快速定位问题 |
| `ERROR_FILE` | `ERROR`+ | 错误日志，故障排查   |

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

| 模块                                                      | 协作方式                                                             |
|---------------------------------------------------------|------------------------------------------------------------------|
| `ddf-common-core`                                       | 提供 `LogErrorEvent`、`SpringContextHolder`、`EnvironmentHelper`      |
| `ddf-common-alarm`                                      | `LogErrorNotify` 监听 `ErrorInterceptorAppender` 发布的 `LogErrorEvent` |
| `ddf-common-mvc`                                        | `UserContextUtil` 中的用户 ID 可通过 MDC 自动注入日志上下文                      |
| `ddf-common-governance-starter`                         | Actuator 暴露 `/actuator/loggers` 端点，支持动态调整日志级别                    |
| `ddf-common-starter-web` / `ddf-common-starter-default` | 默认使用 Logback；若需要 Log4j2，需排除 `spring-boot-starter-logging` 并引入本模块 |

---

## 7. FAQ

**Q1：引入后日志完全不输出怎么办？**
1. 确认 `log4j2.xml` 放在 `src/main/resources` 目录下
2. 确认已排除 `spring-boot-starter-logging`（Logback）
3. 检查 `Configuration status="warn"` 是否有配置解析错误输出到控制台

**Q2：告警发送失败再次打印 `ERROR` 日志会引发死循环吗？**
不会。`ErrorInterceptorAppender` 与 `AlarmDispatcher` 均在 MDC / `ThreadContext` 中设置 `ddf.alarm.dispatching=true`（可跨 `<Async>`/`<asyncRoot>` 传递），且自动跳过 `com.ddf.boot.common.alarm.*` 与 `com.ddf.boot.common.log4j.*` 命名空间日志。

**Q3：Spring 容器启动前打印 ERROR 日志会报错或影响启动性能吗？**
不会。容器未激活时 `ErrorInterceptorAppender` 会直接短路返回，不执行堆栈格式化与主机/应用名查询，且 `ignoreExceptions=true` 确保拦截器内部任何异常都不会影响正常日志输出。

**Q4：是否可以与 Logback 共存？**
不建议。SLF4J 只能绑定一个实现，切换为 Log4j2 时务必排除 `spring-boot-starter-logging`。

**Q5：`includeLocation="false"` 有什么影响？**
关闭位置信息（类名、行号）可显著提升异步日志吞吐量；仅在必须输出行号排查时开启。

---

## 8. 参考

- 参考配置：`src/main/resources/log4j2_demo.xml`
- 源码：`com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender`
- Log4j2 官方文档：https://logging.apache.org/log4j/2.x/manual/
- Disruptor 文档：https://lmax-exchange.github.io/disruptor/
