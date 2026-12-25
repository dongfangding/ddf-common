# CLAUDE.md

## 模块简介

提供统一的告警分发、静默窗口、渠道配额与多渠道渲染能力，支持代码异常、Log4j2 错误/致命日志、分表巡检以及业务自定义告警。

## 核心类

| 类路径                                                         | 功能                                                                                 |
|-------------------------------------------------------------|------------------------------------------------------------------------------------|
| `com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher`      | 统一告警分发器（静默窗口、多渠道扇出、故障隔离、同步/异步执行）                                                   |
| `com.ddf.boot.common.alarm.model.AlarmMessage`              | 平台无关不可变结构化告警消息（场景、级别、路由键、文本行/概览/分段区块、去重键，自动防御性拷贝并过滤空元素）                            |
| `com.ddf.boot.common.alarm.enums.AlarmScene`                | 告警场景（`CODE_EXCEPTION` / `BIZ_RESOURCE`）                                            |
| `com.ddf.boot.common.alarm.enums.AlarmLevel`                | 告警级别（`INFO` / `WARNING` / `CRITICAL`）                                              |
| `com.ddf.boot.common.alarm.channel.AlarmChannel`            | 告警渠道策略接口（`getChannelType`、`isEnabled(scene, routeKey)`、`send`）                     |
| `com.ddf.boot.common.alarm.channel.DingTalkAlarmChannel`    | 钉钉渠道深适配器（按场景路由、UTF-8 字节预算截断 Markdown、HmacSHA256 加签、机器人维度每日配额）                      |
| `com.ddf.boot.common.alarm.channel.LarkAlarmChannel`        | Lark 渠道深适配器（按场景路由、UTF-8 字节预算截断 Post/Interactive 卡片、加签）                             |
| `com.ddf.boot.common.alarm.channel.AlarmFrequencyControl`   | 跨渠道静默窗口策略（默认 `RedisAlarmFrequencyControl`，含应用名命名空间前缀隔离）                            |
| `com.ddf.boot.common.alarm.channel.ChannelQuotaControl`     | 渠道每日配额策略（默认 `RedisChannelQuotaControl`，按渠道+场景+机器人令牌摘要维度计数）                         |
| `com.ddf.boot.common.alarm.transport.DingTalkTransport`     | 钉钉底层传输 seam（默认 `DefaultDingTalkClient`，禁用 SDK 日志、显式超时与 `errcode==0` 校验、凭据脱敏与响应体截断） |
| `com.ddf.boot.common.alarm.transport.LarkTransport`         | Lark 底层传输 seam（默认 JDK `HttpClient`，Webhook/userInfo 脱敏与响应体截断）                      |
| `com.ddf.boot.common.alarm.notify.CodeExceptionNotify`      | `GlobalExceptionEvent` 监听入口（错误码精确匹配、异常消息子串匹配、Ant 风格 URL 忽略）                        |
| `com.ddf.boot.common.alarm.notify.LogErrorNotify`           | `LogErrorEvent` 监听入口（承接 `ddf-common-log4j` 事件）                                     |
| `com.ddf.boot.common.alarm.notify.TableNotifyImpl`          | 分表巡检告警构造入口（凭据脱敏连接串，经由 `AlarmDispatcher` 全渠道扇出）                                     |
| `com.ddf.boot.common.alarm.config.AlarmProperties`          | 通用静默窗口、日志告警开关/窗口与 `biz-resource-mapping-code` 配置                                   |
| `com.ddf.boot.common.alarm.config.ExceptionAlarmProperties` | 异常告警开关与忽略规则配置                                                                      |
| `com.ddf.boot.common.alarm.enums.AlarmRedisKeyEnum`         | 静默窗口与渠道每日配额 Redis Key 定义                                                           |

## 使用说明

### 1. 配置告警渠道

```yaml
customizer:
  infra:
    alarm:
      silence-duration: 5m                 # 默认静默窗口时长
      log-error-enabled: true              # 是否开启 Log4j2 ERROR/FATAL 日志告警
      log-error-silence-duration: 60s      # 日志告警静默窗口（按应用+loggerName 去重）
      biz-resource-mapping-code: ""        # 可选：业务资源告警复用 mapping-exception 的映射编码；为空时直接使用 biz-resource
      exception:
        enabled: true                      # 是否开启异常告警
        ignore-code-or-message-list: []    # 忽略告警的错误码（精确匹配）或异常消息关键字（子串匹配）
        ignore-url-list: []                # 忽略告警的接口路径（支持 Ant 风格，如 /actuator/**）
      tablescan:
        enabled: false                     # 是否开启分表巡检
      dingtalk:
        daily-limit: 100                   # 钉钉每日渠道配额（按场景+机器人令牌摘要独立计数，<=0 不限制）
        code-exception:
          enabled: true
          access-token: "xxx"
          secret: "xxx"
        biz-resource:
          enabled: true
          access-token: "yyy"
          secret: "yyy"
        mapping-exception:                 # 可选：按应用名（CODE_EXCEPTION）或自定义 routeKey / biz-resource-mapping-code 路由
          order-service:
            enabled: true
            access-token: "zzz"
            secret: "zzz"
      lark:
        code-exception:
          enabled: true
          webhook-url: "https://open.larksuite.com/open-apis/bot/v2/hook/xxx"
          secret: "xxx"
        biz-resource:
          enabled: true
          webhook-url: "https://open.larksuite.com/open-apis/bot/v2/hook/yyy"
          secret: "yyy"
```

### 2. 发送自定义告警

通过构造器注入 `AlarmDispatcher` 即可统一享受静默窗口、多渠道路由与单渠道故障隔离：

```java
public class OrderAlarmService {

    private final AlarmDispatcher alarmDispatcher;

    public OrderAlarmService(AlarmDispatcher alarmDispatcher) {
        this.alarmDispatcher = alarmDispatcher;
    }

    public void sendAlarm(String title, List<String> lines) {
        AlarmMessage message = AlarmMessage.builder()
                .title(title)
                .scene(AlarmScene.CODE_EXCEPTION)
                .level(AlarmLevel.CRITICAL)
                .lines(lines)
                .dedupKey("biz:pay-timeout")
                .build();
        alarmDispatcher.dispatchAsync(message);
    }
}
```

### 3. 自定义告警渠道 / 静默窗口 / 渠道配额

- 注册自定义 `AlarmChannel` Bean 即可自动与内置 DingTalk / Lark 渠道并行接收全场景告警；
- 所有默认 Bean（`AlarmDispatcher`、`DingTalkAlarmChannel`、`LarkAlarmChannel`、`CodeExceptionNotify`、`LogErrorNotify`、`TableNotify`、`TableScan`、`globalExceptionExecutor` 等）均带 `@ConditionalOnMissingBean`，支持按需覆盖；
- 注册 `AlarmFrequencyControl` 或 `ChannelQuotaControl` Bean 即可替换默认 Redis 实现；
- 注册 `DingTalkTransport` / `LarkTransport` Bean 可替换底层网络发送实现（单测中可直接注入内存 lambda）。

## 注意事项

1. **配置前缀**：统一 `customizer.infra.alarm.*`。
2. **路由语义**：`CODE_EXCEPTION` 场景 `routeKey` 为空时默认回退为 `spring.application.name`；`BIZ_RESOURCE` 场景 `routeKey` 为空时**不**回退应用名，直接使用 `biz-resource` 配置（如需复用 `mapping-exception`，显式配置 `biz-resource-mapping-code` 或消息 `routeKey`）。
3. **可选依赖降级**：未引入 `ddf-common-redis` / Spring Data Redis 或 `spring-cloud-context` 时，核心告警分发链路仍可正常启动与发送；Redis 异常或动态配置刷新异常时静默窗口与配额检查自动 fail-open 放行。
4. **Redis Key 规范**：静默窗口键为 `{applicationName}:alarm:silence:{dedupKey}`（多应用隔离）；钉钉渠道配额键为 `limit:alarm:quota:dingtalk:{scene}:{shortTokenHash}:{yyyyMMdd}`（机器人维度隔离）。
5. **与日志模块解耦**：本模块不依赖 `ddf-common-log4j`，通过消费 `ddf-common-core` 中的 `LogErrorEvent` 接收日志告警。
