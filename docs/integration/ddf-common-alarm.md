# ddf-common-alarm 接入指南

> 统一告警通知：通过 `AlarmDispatcher` 编排静默窗口、多渠道 `AlarmChannel` 扇出与单渠道故障隔离，内置钉钉 / Lark 渠道、异常自动告警、Log4j2 错误日志告警及分表巡检通知。

## 核心能力

| 能力       | 说明                                                 | 关键类 / 入口                                                                                        |
|----------|----------------------------------------------------|-------------------------------------------------------------------------------------------------|
| 告警分发器    | 统一调度静默窗口判定、全渠道扇出、故障隔离与同步/异步投递                      | `dispatcher.AlarmDispatcher`                                                                    |
| 告警渠道 SPI | 渠道适配器抽象，按 `AlarmScene` 与 `routeKey` 路由目标机器人        | `channel.AlarmChannel`                                                                          |
| 钉钉渠道     | 钉钉机器人（Markdown 渲染 + 机器人维度每日配额），支持加签                | `channel.DingTalkAlarmChannel`                                                                  |
| Lark 渠道  | Lark 机器人（Post 富文本 / Interactive 卡片渲染），支持加签         | `channel.LarkAlarmChannel`                                                                      |
| 静默窗口     | 跨渠道前置去重防风暴（默认 Redis 5 分钟）                          | `channel.AlarmFrequencyControl` / `RedisAlarmFrequencyControl`                                  |
| 渠道配额     | 单渠道周期总量限制（如钉钉每日限额，与静默窗口正交）                         | `channel.ChannelQuotaControl` / `RedisChannelQuotaControl`                                      |
| 结构化告警消息  | 不可变 `@Value @Builder` 载体（场景、级别、标题、概览、区块、去重键）       | `model.AlarmMessage` / `enums.AlarmScene` / `enums.AlarmLevel`                                  |
| 自动告警监听器  | 监听 `GlobalExceptionEvent` / `LogErrorEvent` / 分表巡检 | `notify.CodeExceptionNotify` / `LogErrorNotify` / `TableNotifyImpl`                             |
| 配置属性     | 告警总开关/静默窗口/钉钉/Lark/异常告警过滤                          | `config.AlarmProperties` / `DingTalkProperties` / `LarkProperties` / `ExceptionAlarmProperties` |

## 接入方式

### 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-alarm</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> 直接依赖 `ddf-common-core`；`ddf-common-redis` 与 `spring-cloud-context` 为 `optional`（无 Redis 时自动降级跳过静默窗口与配额）；如需 Log4j2 错误日志告警，须同时引入 `ddf-common-log4j`。

告警组件由 `AlarmAutoConfiguration` 通过 `META-INF/spring/...AutoConfiguration.imports` 自动装配，引入依赖后**无需额外注解**即可生效。

### 关键配置

```yaml
customizer:
  infra:
    alarm:
      silence-duration: 5m                # 默认静默窗口（AlarmProperties）
      log-error-enabled: true             # 是否开启 Log4j2 ERROR/FATAL 日志告警
      log-error-silence-duration: 60s     # 日志告警默认静默窗口
      biz-resource-mapping-code: ""       # 可选：为分表/业务资源告警指定 mapping-exception 中的路由码
      dingtalk:
        daily-limit: 100                  # 单个机器人每日发送数量上限
        code-exception:
          enabled: true
          access-token: "xxx"
          secret: "xxx"
        biz-resource:
          enabled: false
        mapping-exception: {}
      lark:
        code-exception:
          enabled: true
          webhook-url: "https://open.larksuite.com/open-apis/bot/v2/hook/xxx"
          secret: "xxx"
      exception:
        enabled: true
        ignore-code-or-message-list: []   # 忽略告警的错误码（精确）或异常消息关键字（包含）
        ignore-url-list: []               # 忽略告警的接口（支持 Ant 路径模式）
```

### 发送告警

业务方注入 `AlarmDispatcher` 发送结构化 `AlarmMessage`：

```java
@Autowired
private AlarmDispatcher alarmDispatcher;

public void sendAlarm(String title, List<String> lines) {
    AlarmMessage message = AlarmMessage.builder()
            .scene(AlarmScene.BIZ_RESOURCE)
            .level(AlarmLevel.WARN)
            .title(title)
            .lines(lines)
            .dedupKey("biz:pay-timeout")
            .build();
    alarmDispatcher.dispatchAsync(message);
}
```

## 扩展点

### 1. AlarmChannel 告警渠道 SPI

实现 `AlarmChannel` 并注册为 Bean，即被 `AlarmDispatcher` 自动聚合并行扇出：

```java
@Component
public class SmsAlarmChannel implements AlarmChannel {

    @Override
    public String getChannelType() {
        return "sms";
    }

    @Override
    public boolean isEnabled(AlarmScene scene, String routeKey) {
        return true;
    }

    @Override
    public void send(AlarmMessage message) {
        // 按自身能力渲染 message.getTitle() / getOverview() / getSections() / getLines()
    }
}
```

### 2. AlarmFrequencyControl 静默窗口（可替换）

默认 `RedisAlarmFrequencyControl` 使用 Redis `SETNX` 控制静默窗口。注册自定义 `AlarmFrequencyControl` Bean（`@ConditionalOnMissingBean`）即可整体替换：

```java
@Component
public class MyAlarmFrequencyControl implements AlarmFrequencyControl {

    @Override
    public boolean tryAcquire(String alarmKey, Duration silenceWindow) {
        // 返回 false 表示本次告警在静默窗口内被抑制
        return true;
    }
}
```

## 注意事项

1. **配置前缀**：统一在 `customizer.infra.alarm.*` 下（`AlarmProperties`、`dingtalk`、`lark`、`exception`）。
2. **故障隔离与 fail-open**：单渠道发送失败抛出 `AlarmSendException` 不会中断其他渠道；Redis 静默窗口与钉钉每日配额在 Redis 故障时均 fail-open 放行，避免漏报。
3. **Log4j2 错误日志联动**：`ErrorInterceptorAppender` 位于 `ddf-common-log4j`（包名 `com.ddf.boot.common.log4j.appender`），发布 `LogErrorEvent` 后由本模块 `LogErrorNotify` 消费。
4. **异常来源**：异常自动告警依赖 `ddf-common-mvc` 发布的 `GlobalExceptionEvent`。

