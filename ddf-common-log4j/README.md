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

## 2. Maven Dependency & Global Log4j2 Switching

### 2.1 Design Rationale: Why a Dedicated `ddf-common-log4j-bom`?

Almost every official or third-party Spring Boot starter (`spring-boot-starter-web`, `cache`, `data-redis`, `actuator`, `jdbc`, `test`, etc.) transitively depends on `spring-boot-starter` → `spring-boot-starter-logging` (Logback). Managing logging in a shared library faces three classic pitfalls:

1. **Why not exclude `spring-boot-starter-logging` in every `ddf-common-*` atomic module?**
    - **Incomplete**: Even if every `ddf-common-*` module excluded it, adding a single direct starter in the business app (e.g. `spring-boot-starter-actuator` or `spring-boot-starter-amqp`) brings Logback right back and triggers `Multiple SLF4J providers`.
    - **Breaks Logback consumers**: External users who only import `ddf-common-core` or `ddf-common-mvc` expecting Spring Boot's default Logback would lose their SLF4J binding unexpectedly.
    - Therefore, all atomic `ddf-common-*` modules remain **log-implementation-neutral** and code strictly against `slf4j-api`.
2. **Why isn't depending on `ddf-common-log4j` (or `ddf-common-starter-default`) alone enough?**
    - Although `ddf-common-log4j` excludes `spring-boot-starter-logging` on its own `spring-boot-starter` and `ddf-common-core` dependencies, under Maven's nearest-definition mediation rule, once an application uses `ddf-common-starter-default` (depth 3 to `spring-boot-starter`) and declares any direct `spring-boot-starter-*` (depth 2), the shallower direct starter wins and resurrects Logback.
3. **Why not put `<dependencyManagement>` directly inside `ddf-common-log4j/pom.xml`?**
    - Maven ignores `<dependencyManagement>` from regular `jar` dependencies. Forcing consumers to `<scope>import</scope>` a `packaging=jar` module pulls in the entire `ddf-common` parent chain (hundreds of managed entries), forces consumers to declare the same coordinate twice (`pom` + `jar`), and violates standard Maven/Gradle BOM conventions.
    - The dedicated pure-POM **`ddf-common-log4j-bom`** inherits directly from `ddf-common-parent` (sibling to `ddf-common-dependency`) and contains **only one rule**: excluding `spring-boot-starter-logging` from `org.springframework.boot:spring-boot-starter` once for the entire project.

---

### 2.2 Scenario A: Switch Entire App to Log4j2 (Standard BOM Import — Recommended)

Import `ddf-common-log4j-bom` **before** `ddf-common-dependency` / `spring-boot-dependencies` in `<dependencyManagement>`, then add `ddf-common-log4j` (or `ddf-common-starter-web` / `ddf-common-starter-default`) to `<dependencies>`:

```xml
<dependencyManagement>
    <dependencies>
        <!-- 1. Must appear BEFORE ddf-common-dependency / spring-boot-dependencies:
                globally excludes spring-boot-starter-logging from all spring-boot-starter-* -->
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-log4j-bom</artifactId>
            <version>${ddf-common.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>

        <!-- 2. Main BOM -->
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
    <!-- Add Log4j2 module (or ddf-common-starter-web / ddf-common-starter-default) -->
    <dependency>
        <groupId>io.github.dongfangding</groupId>
        <artifactId>ddf-common-log4j</artifactId>
    </dependency>

    <!-- Any number of additional ddf-common-* or official/third-party spring-boot-starter-*
         (including spring-boot-starter-test) need ZERO manual <exclusion> blocks -->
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

> **Import order matters**: `ddf-common-log4j-bom` MUST be declared before `ddf-common-dependency` (and any direct `spring-boot-dependencies` import). Maven follows first-declaration-wins for `<dependencyManagement>`.

---

### 2.3 Scenario B: Application Inherits `spring-boot-starter-parent`

If your application declares `<parent>org.springframework.boot:spring-boot-starter-parent</parent>`, the exact same `<dependencyManagement>` block in the child POM works out of the box (child POM `<dependencyManagement>` imports take precedence over the parent POM's `spring-boot-dependencies`):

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

### 2.4 Scenario C: Keep Spring Boot's Default Logback

- **Using atomic modules** (`ddf-common-core`, `ddf-common-mvc`, `ddf-common-redis`, etc.): **No extra steps needed** — simply omit `ddf-common-log4j-bom` and `ddf-common-log4j` to use default Logback.
- **Using aggregated starters** (`ddf-common-starter-web` / `ddf-common-starter-default`, which include `ddf-common-log4j` by default): omit `ddf-common-log4j-bom`, exclude `ddf-common-log4j` in one place, and add `spring-boot-starter-logging`:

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

### 2.5 Build-Time Guardrail & Dependency Tree Verification (Optional)

1. **Catch rare third-party jars depending directly on `logback-classic`** (bypassing `spring-boot-starter`) by adding a `maven-enforcer-plugin` rule in your business parent POM:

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

2. **Verify the resolved logging tree**: confirm only `spring-boot-starter-log4j2` (`log4j-slf4j2-impl` / `log4j-core` / `log4j-jul`) appears, with no `spring-boot-starter-logging`, `logback-classic`, or `log4j-to-slf4j`:

```bash
mvn dependency:tree -Dincludes=org.springframework.boot:spring-boot-starter-logging,ch.qos.logback,org.springframework.boot:spring-boot-starter-log4j2,org.apache.logging.log4j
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

| Appender     | Filter level | Purpose                                   |
|--------------|--------------|-------------------------------------------|
| `INFO_FILE`  | `INFO`+      | Full logs, retained for 30 days           |
| `WARN_FILE`  | `WARN`+      | Warning logs for quick issue localization |
| `ERROR_FILE` | `ERROR`+     | Error logs for troubleshooting            |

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

| Module                                                  | How They Cooperate                                                                                                 |
|---------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------|
| `ddf-common-core`                                       | Supplies `LogErrorEvent`, `SpringContextHolder`, `EnvironmentHelper`                                               |
| `ddf-common-alarm`                                      | `LogErrorNotify` subscribes to `LogErrorEvent` published by `ErrorInterceptorAppender`                             |
| `ddf-common-mvc`                                        | User ID from `UserContextUtil` can be injected into the log context via MDC                                        |
| `ddf-common-governance-starter`                         | Actuator exposes `/actuator/loggers` endpoint for dynamic level adjustment                                         |
| `ddf-common-log4j-bom`                                  | Optional pure-POM BOM; import before `ddf-common-dependency` to exclude Logback across all `spring-boot-starter-*` |
| `ddf-common-starter-web` / `ddf-common-starter-default` | Includes this module by default; pair with `ddf-common-log4j-bom` when adding extra Spring Boot starters           |

---

## 7. FAQ

**Q1: No logs are output or startup warns `Multiple SLF4J providers`?**

1. Confirm `ddf-common-log4j-bom` is imported **before** `ddf-common-dependency` / `spring-boot-dependencies` in `<dependencyManagement>` (or `spring-boot-starter-logging` is excluded manually).
2. Run `mvn dependency:tree -Dincludes=org.springframework.boot:spring-boot-starter-logging,ch.qos.logback,org.apache.logging.log4j` to verify no third-party jar pulls `logback-classic` or `log4j-to-slf4j` directly.
3. Confirm `log4j2.xml` is placed under `src/main/resources` and check `Configuration status="warn"` for XML parsing errors.

**Q2: Will `ErrorInterceptorAppender` cause recursion if alarm delivery logs an `ERROR`?**
No. Both `ErrorInterceptorAppender` and `AlarmDispatcher` set `ddf.alarm.dispatching=true` in MDC/ThreadContext (inherited across `<Async>`/`<asyncRoot>` boundaries), and logs from `com.ddf.boot.common.alarm.*` / `com.ddf.boot.common.log4j.*` are suppressed.

**Q3: Does `ErrorInterceptorAppender` slow down startup or throw before Spring starts?**
No. When the Spring context is not active yet, `append` returns immediately without formatting stack traces or resolving host/application name, and `ignoreExceptions=true` ensures appender errors never break application logging.

**Q4: Can Log4j2 coexist with Logback? Why did Logback reappear after adding another Spring Boot starter?**
No — SLF4J binds a single provider. Logback reappears because Maven's nearest-definition rule lets a shallower direct `spring-boot-starter-*` override deeper transitive exclusions. Importing `ddf-common-log4j-bom` (Sections 2.2 / 2.3) eliminates this globally without per-dependency exclusions.

**Q5: What is the impact of `includeLocation="false"`?**
Disabling location info (class name, line number) significantly improves async logging throughput. Enable it only when line numbers are strictly required.

---

## 8. References

- Reference config: `src/main/resources/log4j2_demo.xml`
- Source: `com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender`
- Log4j2 docs: https://logging.apache.org/log4j/2.x/manual/
- Disruptor docs: https://lmax-exchange.github.io/disruptor/
