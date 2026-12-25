# ddf-common-alarm

> Unified alerting module for Spring Boot 3. Provides centralized silence-window deduplication, robot-dimension channel quota control, multi-channel fan-out with fault isolation, and built-in DingTalk & Lark adapters for exceptions, Log4j2 error logs, table-scan checks, and custom business alerts.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-alarm` solves the **"how to reliably route and deliver system exceptions, error logs, inspection checks, and business alerts without alert storms"** problem.

| Scenario                   | Typical Problem                                                     | What the Module Provides                                                                   |
|----------------------------|---------------------------------------------------------------------|--------------------------------------------------------------------------------------------|
| Global exception alerts    | Unhandled API exceptions go unnoticed                               | `CodeExceptionNotify` listens to `GlobalExceptionEvent` with code/message/Ant-URL filters  |
| Log4j2 ERROR/FATAL alerts  | Background thread errors never reach web handlers                   | `LogErrorNotify` listens to `LogErrorEvent` published by `ddf-common-log4j`                |
| Monthly table-scan checks  | Missing or drifted sharding tables cause month-rollout incidents    | `TableScan` + `TableNotifyImpl` emit structured `BIZ_RESOURCE` alerts                      |
| Custom business alerts     | Critical business thresholds need multi-channel reach               | Inject `AlarmDispatcher` and dispatch platform-agnostic immutable `AlarmMessage`           |
| Multi-channel & anti-storm | Repeated errors flood IM groups or one channel outage breaks others | Unified `AlarmDispatcher` silence window, per-channel isolation, and robot-dimension quota |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-alarm</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> `ddf-common-redis` and `spring-cloud-context` are optional dependencies. Without Redis or Spring Cloud Context on the classpath, the core alarm dispatching pipeline still starts cleanly and dispatches alerts (skipping Redis-backed silence window / daily quota).

---

## 3. Configuration

All properties live under `customizer.infra.alarm.*`:

```yaml
customizer:
  infra:
    alarm:
      silence-duration: 5m                 # Default silence window per dedupKey
      log-error-enabled: true              # Enable Log4j2 ERROR/FATAL log alerting
      log-error-silence-duration: 60s      # Silence window for log alerts (per app + loggerName)
      biz-resource-mapping-code: ""        # Optional mapping-exception key for BIZ_RESOURCE (empty uses biz-resource directly)
      exception:
        enabled: true                      # Enable GlobalExceptionEvent alerting
        ignore-code-or-message-list:       # Exact match for errorCode; substring match for errorMessage/stack trace
          - "E_IGNORED"
          - "known degraded error"
        ignore-url-list:                   # Supports Ant-style path patterns
          - "/actuator/**"
          - "/health/check"
      tablescan:
        enabled: false                     # Enable monthly table inspection
      dingtalk:
        daily-limit: 100                   # Per-robot daily quota (scene + SHA-256 token hash); <= 0 disables
        code-exception:
          enabled: true
          access-token: "your-code-token"
          secret: "SEC..."
        biz-resource:
          enabled: true
          access-token: "your-biz-token"
          secret: "SEC..."
        mapping-exception:                 # Optional per-routeKey overrides
          order-service:
            enabled: true
            access-token: "your-order-token"
            secret: "SEC..."
      lark:
        code-exception:
          enabled: true
          webhook-url: "https://open.larksuite.com/open-apis/bot/v2/hook/xxx"
          secret: "your-secret"
        biz-resource:
          enabled: true
          webhook-url: "https://open.larksuite.com/open-apis/bot/v2/hook/yyy"
          secret: "your-secret"
```

### Routing Semantics

- **`AlarmScene.CODE_EXCEPTION`**: When `AlarmMessage.routeKey` is blank, channels fall back to `spring.application.name` to look up `mapping-exception`, then fall back to `code-exception`.
- **`AlarmScene.BIZ_RESOURCE`**: When `AlarmMessage.routeKey` is blank, channels do **not** fall back to `spring.application.name` — they route directly to `biz-resource`. Set `customizer.infra.alarm.biz-resource-mapping-code` (or `AlarmMessage.routeKey`) to explicitly reuse a `mapping-exception` entry.

---

## 4. Core API

### 4.1 Dispatching Custom Alerts

Inject `AlarmDispatcher` and build an immutable `AlarmMessage` (via `AlarmMessage.builder()` or `AlarmMessage.of(title, lines)`):

```java
@Service
public class OrderMonitorService {

    private final AlarmDispatcher alarmDispatcher;

    public OrderMonitorService(AlarmDispatcher alarmDispatcher) {
        this.alarmDispatcher = alarmDispatcher;
    }

    public void notifyBacklog(long backlog) {
        AlarmMessage message = AlarmMessage.builder()
                .title("Order backlog alert")
                .scene(AlarmScene.CODE_EXCEPTION)
                .level(AlarmLevel.WARNING)
                .lines(List.of("Current pending orders: " + backlog))
                .dedupKey("biz:order-backlog")
                .silenceDuration(Duration.ofMinutes(10))
                .build();
        alarmDispatcher.dispatchAsync(message);
    }
}
```

Use `alarmDispatcher.dispatch(message)` when you need synchronous execution and an `AlarmDispatchResult` summary (`isSilenced()`, `getSucceededChannels()`, `getFailedChannels()`).

### 4.2 Structured Rich Messages

Populate `overview` (`List<AlarmMessage.Field>`) and/or `sections` (`List<AlarmMessage.Section>`) for rich rendering:

- `DingTalkAlarmChannel` renders structured Markdown with a 16,000-byte UTF-8 truncation budget (preserving UTF-16 surrogate pairs).
- `LarkAlarmChannel` renders Interactive Cards (level-colored headers: `INFO` -> turquoise, `WARNING` -> orange, `CRITICAL` -> red) capped at 40 elements, 6,000 UTF-8 bytes per block, and 20,000 UTF-8 bytes cumulative (flat messages render as Post with a 16,000-byte UTF-8 budget).

### 4.3 Redis Key Conventions

- **Silence window** (`RedisAlarmFrequencyControl`): `{applicationName}:alarm:silence:{dedupKey}` (falls back to `alarm:silence:{dedupKey}` if application name is blank). Isolates custom business `dedupKey` values per application.
- **Channel daily quota** (`RedisChannelQuotaControl`): `limit:alarm:quota:{channelType}:{scene}:{shortTokenHash}:{yyyyMMdd}` (robot-dimension isolation without leaking raw access tokens).

---

## 5. Extension Points

### 5.1 Custom Alarm Channel

Implement `AlarmChannel` and register it as a Spring Bean. Custom channels automatically run alongside the built-in DingTalk and Lark channels for all alarm scenes:

```java
public class WeComAlarmChannel implements AlarmChannel {

    @Override
    public String getChannelType() {
        return "wecom";
    }

    @Override
    public boolean isEnabled(AlarmScene scene, String routeKey) {
        return true;
    }

    @Override
    public void send(AlarmMessage message) {
        // Render AlarmMessage and send to WeCom robot
    }
}
```

### 5.2 Replacing Default Beans

All default beans in `AlarmAutoConfiguration` and `AlarmThreadConfig` use `@ConditionalOnMissingBean` and can be overridden cleanly:

- `AlarmFrequencyControl` / `ChannelQuotaControl`: replace Redis-backed silence window or daily quota controls
- `DingTalkTransport` / `LarkTransport`: replace HTTP transport (ideal for in-memory unit testing)
- `DingTalkAlarmChannel` / `LarkAlarmChannel` / `AlarmDispatcher` / `CodeExceptionNotify` / `LogErrorNotify` / `TableNotify` / `TableScan` / `globalExceptionExecutor`

---

## 6. Interplay with Other Modules

| Module             | How They Cooperate                                                                             |
|--------------------|------------------------------------------------------------------------------------------------|
| `ddf-common-core`  | Supplies `GlobalExceptionEvent`, `LogErrorEvent`, `EnvironmentHelper`, `GlobalAntMatcher`      |
| `ddf-common-log4j` | `ErrorInterceptorAppender` publishes `LogErrorEvent`, consumed by `LogErrorNotify`             |
| `ddf-common-redis` | Optional; enables `RedisAlarmFrequencyControl` and `RedisChannelQuotaControl`                  |
| `ddf-common-mvc`   | `GlobalExceptionProcessor` publishes `GlobalExceptionEvent`, consumed by `CodeExceptionNotify` |

---

## 7. FAQ

**Q1: What happens if Redis is unavailable or not on the classpath?**
Without Redis classes/beans, silence window and daily quota beans are skipped and alerts still dispatch. If Redis fails at runtime, both silence-window and quota checks fail-open so critical alerts are not dropped.

**Q2: How does `ignore-code-or-message-list` match exceptions?**
`errorCode` uses exact match; `errorMessage` uses substring match so keywords match multi-line stack traces from `GlobalExceptionProcessor`. Blank entries are ignored.

**Q3: Does `AlarmDispatcher` prevent log-alarm feedback loops?**
Yes. `AlarmDispatcher` sets MDC flag `ddf.alarm.dispatching=true` during dispatch, and `ddf-common-log4j`'s `ErrorInterceptorAppender` suppresses events carrying that MDC flag as well as logs from `com.ddf.boot.common.alarm.*`.

**Q4: What happens if no channel is enabled for a scene?**
`AlarmDispatcher.dispatch` returns `AlarmDispatchResult.skipped()` without consuming the silence window.

---

## 8. References

- Source: `AlarmAutoConfiguration`, `AlarmDispatcher`, `AlarmMessage`, `AlarmChannel`, `AlarmProperties`
- DingTalk robot docs: https://open.dingtalk.com/document/robots/custom-robot-access
- Lark robot docs: https://open.feishu.cn/document/ukTMukTMukTM/ucTM5YjL3ETO24yNxkjN
