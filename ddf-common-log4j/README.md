# ddf-common-log4j

> Log4j2 logging integration module for Spring Boot 3. Aggregates `spring-boot-starter-log4j2` + `disruptor`, provides async logging, level isolation, daily rolling, and `ErrorInterceptorAppender` to bridge `ERROR`/`FATAL` logs to Spring `LogErrorEvent` for alerting.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-log4j` solves **"high-performance async log output"** and **"capturing `ERROR`/`FATAL` logs as Spring events without coupling logging to alerting channels"**.

| Category                 | Typical Problem                                                  | What the Module Provides                                                  |
|--------------------------|------------------------------------------------------------------|---------------------------------------------------------------------------|
| High-concurrency logging | Synchronous logging blocks business threads, reducing throughput | `disruptor` + `AsyncLogger` for fully async, lock-free log output         |
| Log level separation     | INFO / WARN / ERROR mixed in one file makes troubleshooting hard | `ThresholdFilter` routes each level to independent files                  |
| Distributed tracing      | Logs lack user identity and trace IDs                            | Supports `%X{user_id}`, `%X{trace_id}` and other MDC variables            |
| Error log alerting       | Background-thread `ERROR`/`FATAL` logs never reach MVC handlers  | `ErrorInterceptorAppender` publishes `LogErrorEvent` with loop protection |
| Log rotation             | Log files grow unbounded, filling up disk                        | `TimeBasedTriggeringPolicy` daily rolling with 30-day retention           |

---

## 2. Maven Dependency

Direct dependency:

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-log4j</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> This module already excludes `spring-boot-starter-logging` (Logback) on its transitive Spring starters.

If your application directly depends on `spring-boot-starter-web`, exclude the default logger:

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

## 3. Minimum Configuration

Create `log4j2.xml` (or `log4j2-spring.xml`) in `src/main/resources`. See `src/main/resources/log4j2_demo.xml` for the full reference configuration:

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

### Enable fully-async mode

Add to JVM startup arguments:

```bash
-Dlog4j2.contextSelector=org.apache.logging.log4j.core.async.AsyncLoggerContextSelector
```

Or specify the config path in `application.yml`:

```yaml
logging:
  config: classpath:log4j2.xml
```

---

## 4. Core Capabilities

### 4.1 Asynchronous logging

Includes `disruptor` to enable lock-free async logging via `asyncRoot` / `AsyncAppender`:
- Business threads only push log events into the `RingBuffer`, avoiding disk I/O blocking
- Background threads flush batches to disk

### 4.2 Level isolation

Routes log levels to separate files via `ThresholdFilter`:

| Appender     | Filter level | Purpose                                    |
|--------------|--------------|--------------------------------------------|
| `INFO_FILE`  | `INFO`+      | Full logs, retained for 30 days            |
| `WARN_FILE`  | `WARN`+      | Warning logs for quick issue localization  |
| `ERROR_FILE` | `ERROR`+     | Error logs for troubleshooting             |

### 4.3 `ErrorInterceptorAppender` (`ERROR`/`FATAL` Event Bridge)

`com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender` (`@Plugin(name = "ErrorInterceptor")`) intercepts `ERROR` and `FATAL` logs (`level.isMoreSpecificThan(Level.ERROR)`) and publishes `LogErrorEvent` (`ddf-common-core`) to the active Spring `ApplicationContext`:

- **Decoupled from alarm channels**: No dependency on Redis or IM SDKs. When `ddf-common-alarm` is present, `LogErrorNotify` listens to `LogErrorEvent` and dispatches via `AlarmDispatcher`.
- **Multi-layer anti-recursion protection**:
  - Sets both `PUBLISHING` `ThreadLocal` and Log4j2 `ThreadContext` (`ddf.alarm.dispatching=true`) during `append`, blocking both synchronous and `<Async>`/`<asyncRoot>` cross-thread re-entrant loops
  - Skips logs containing `"全局异常捕获到请求异常"` or `"全局异常捕获到告警异常"` (already handled by `CodeExceptionNotify`)
  - Skips `ALARM_FILE`, `com.ddf.boot.common.alarm.*`, and `com.ddf.boot.common.log4j.*` loggers
- **Startup safety & bounded payloads**:
  - Short-circuits before formatting message/stack trace or resolving host/application name when the Spring context is not active
  - Caps formatted stack traces at `16,384` chars with truncation notice without splitting UTF-16 surrogate pairs
  - Caches `applicationName` once Spring context is active (including empty values) to avoid repeated container lookups

### 4.4 MDC variables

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

## 5. Advanced Usage / Extension Points

### 5.1 Environment-specific configuration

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

### 5.2 Dynamic log level adjustment

Modify levels dynamically via Actuator endpoint (requires `ddf-common-governance-starter`):

```bash
curl -X POST "http://localhost:8080/actuator/loggers/com.ddf.boot.common" \
  -H "Content-Type: application/json" \
  -d '{"configuredLevel": "DEBUG"}'
```

---

## 6. Interplay with Other Modules

| Module                                                  | How They Cooperate                                                                               |
|---------------------------------------------------------|--------------------------------------------------------------------------------------------------|
| `ddf-common-core`                                       | Supplies `LogErrorEvent`, `SpringContextHolder`, `EnvironmentHelper`                             |
| `ddf-common-alarm`                                      | `LogErrorNotify` subscribes to `LogErrorEvent` published by `ErrorInterceptorAppender`           |
| `ddf-common-mvc`                                        | User ID from `UserContextUtil` can be injected into the log context via MDC                      |
| `ddf-common-governance-starter`                         | Actuator exposes `/actuator/loggers` endpoint for dynamic level adjustment                       |
| `ddf-common-starter-web` / `ddf-common-starter-default` | Defaults to Logback; to use Log4j2, exclude `spring-boot-starter-logging` and import this module |

---

## 7. FAQ

**Q1: No logs are output after importing this module?**
1. Confirm `log4j2.xml` is placed under `src/main/resources`
2. Confirm `spring-boot-starter-logging` (Logback) has been excluded
3. Check `Configuration status="warn"` for configuration parsing errors printed to console

**Q2: Will `ErrorInterceptorAppender` cause recursion if alarm delivery logs an `ERROR`?**
No. Both `ErrorInterceptorAppender` and `AlarmDispatcher` set `ddf.alarm.dispatching=true` in MDC/ThreadContext (inherited across `<Async>`/`<asyncRoot>` boundaries), and logs from `com.ddf.boot.common.alarm.*` / `com.ddf.boot.common.log4j.*` are suppressed.

**Q3: Does `ErrorInterceptorAppender` slow down startup or throw before Spring starts?**
No. When the Spring context is not active yet, `append` returns immediately without formatting stack traces or resolving host/application name, and `ignoreExceptions=true` ensures appender errors never break application logging.

**Q4: Can Log4j2 coexist with Logback?**
Not recommended. SLF4J can only bind to one implementation. Always exclude `spring-boot-starter-logging` when using Log4j2.

**Q5: What is the impact of `includeLocation="false"`?**
Disabling location info (class name, line number) significantly improves async logging throughput. Enable it only when line numbers are strictly required.

---

## 8. References

- Reference config: `src/main/resources/log4j2_demo.xml`
- Source: `com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender`
- Log4j2 docs: https://logging.apache.org/log4j/2.x/manual/
- Disruptor docs: https://lmax-exchange.github.io/disruptor/
