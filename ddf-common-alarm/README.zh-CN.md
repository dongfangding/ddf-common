# ddf-common-alarm

> 面向 Spring Boot 3 的统一告警通知模块。提供跨渠道静默窗口去重、机器人维度每日渠道配额、多渠道扇出与单渠道故障隔离，内置钉钉与飞书/Lark 深适配器，统一承接代码异常、Log4j2 错误日志、分表巡检及业务自定义告警。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-alarm` 解决的是 **"如何把系统异常、错误日志、巡检漂移与业务关键事件可靠地路由到多告警渠道，同时避免告警风暴"** 问题。

| 场景       | 典型问题                                   | 模块提供的能力                                                             |
|----------|----------------------------------------|---------------------------------------------------------------------|
| 全局代码异常告警 | 接口抛出未捕获异常无人感知                          | `CodeExceptionNotify` 监听 `GlobalExceptionEvent`，支持错误码/消息/Ant URL 过滤 |
| 日志错误告警   | 异步线程或定时任务中的 ERROR/FATAL 日志无法被 Web 异常拦截 | `LogErrorNotify` 监听 `ddf-common-log4j` 发布的 `LogErrorEvent`          |
| 分表巡检告警   | 下月分表缺失或表结构漂移引发月切故障                     | `TableScan` + `TableNotifyImpl` 产出结构化 `BIZ_RESOURCE` 告警             |
| 业务自定义告警  | 订单积压、支付超时等关键事件需即时触达                    | 注入 `AlarmDispatcher` 发送平台无关不可变 `AlarmMessage`                       |
| 多渠道与防风暴  | 重复报错刷屏或单渠道超时影响其他渠道                     | 统一 `AlarmDispatcher` 静默窗口、单渠道异常隔离与机器人维度配额                           |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-alarm</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> `ddf-common-redis` 与 `spring-cloud-context` 均为可选依赖。即使应用未引入 Redis 或 Spring Cloud Context，核心告警分发链路依然可以正常启动并投递（自动跳过基于 Redis 的静默窗口与每日配额 Bean）。

---

## 3. 配置说明

统一使用 `customizer.infra.alarm.*` 配置前缀：

```yaml
customizer:
  infra:
    alarm:
      silence-duration: 5m                 # 默认静默窗口时长（同一 dedupKey 在窗口内只发一次）
      log-error-enabled: true              # 是否开启 Log4j2 ERROR/FATAL 日志告警
      log-error-silence-duration: 60s      # 日志错误告警静默窗口（按应用+loggerName 去重）
      biz-resource-mapping-code: ""        # 可选：业务资源告警复用 mapping-exception 的映射编码；为空时直接使用 biz-resource
      exception:
        enabled: true                      # 是否开启代码异常自动告警
        ignore-code-or-message-list:       # 错误码精确匹配；异常消息支持子串匹配（适配多行堆栈）
          - "E_IGNORED"
          - "已知降级错误"
        ignore-url-list:                   # 支持 Ant 风格路径匹配
          - "/actuator/**"
          - "/health/check"
      tablescan:
        enabled: false                     # 是否开启分表巡检
      dingtalk:
        daily-limit: 100                   # 钉钉每日渠道配额（按场景+机器人令牌摘要独立计数，<=0 不限制）
        code-exception:
          enabled: true
          access-token: "your-code-token"
          secret: "SEC..."
        biz-resource:
          enabled: true
          access-token: "your-biz-token"
          secret: "SEC..."
        mapping-exception:                 # 可选：按路由键覆盖特定机器人配置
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

### 路由规则说明

- **`AlarmScene.CODE_EXCEPTION`**：当 `AlarmMessage.routeKey` 为空时，默认回退为 `spring.application.name` 查找 `mapping-exception`，未命中再回退到 `code-exception`。
- **`AlarmScene.BIZ_RESOURCE`**：当 `AlarmMessage.routeKey` 为空时**不会**回退为应用名，直接使用 `biz-resource` 配置；如需复用 `mapping-exception` 中的机器人，显式配置 `customizer.infra.alarm.biz-resource-mapping-code` 或指定 `AlarmMessage.routeKey`。

---

## 4. 核心 API

### 4.1 主动发送自定义告警

通过构造器注入 `AlarmDispatcher`，使用 `AlarmMessage.builder()` 或 `AlarmMessage.of(title, lines)` 构建不可变告警消息：

```java
@Service
public class OrderMonitorService {

    private final AlarmDispatcher alarmDispatcher;

    public OrderMonitorService(AlarmDispatcher alarmDispatcher) {
        this.alarmDispatcher = alarmDispatcher;
    }

    public void notifyBacklog(long backlog) {
        AlarmMessage message = AlarmMessage.builder()
                .title("订单积压告警")
                .scene(AlarmScene.CODE_EXCEPTION)
                .level(AlarmLevel.WARNING)
                .lines(List.of("当前积压订单数: " + backlog))
                .dedupKey("biz:order-backlog")
                .silenceDuration(Duration.ofMinutes(10))
                .build();
        alarmDispatcher.dispatchAsync(message);
    }
}
```

需要同步获取分发结果摘要（`isSilenced()`、`getSucceededChannels()`、`getFailedChannels()`）时可调用 `alarmDispatcher.dispatch(message)`。

### 4.2 富结构消息与安全截断

当消息包含 `overview`（`List<AlarmMessage.Field>`）或 `sections`（`List<AlarmMessage.Section>`）时：

- `DingTalkAlarmChannel` 渲染为结构化 Markdown，按 16,000 字节 UTF-8 预算安全截断（不拆分 UTF-16 代理对）。
- `LarkAlarmChannel` 渲染为交互卡片（标题色卡映射：`INFO` 绿松石 / `WARNING` 橙色 / `CRITICAL` 红色），限制最多 40 个元素、单块 6,000 UTF-8 字节、卡片累计 20,000 UTF-8 字节；普通行式消息渲染为 Post 富文本，限制 16,000 UTF-8 字节。

### 4.3 Redis Key 规范

- **静默窗口**（`RedisAlarmFrequencyControl`）：`{applicationName}:alarm:silence:{dedupKey}`（未配置应用名时为 `alarm:silence:{dedupKey}`），确保不同应用的自定义 `dedupKey` 互不干扰。
- **渠道每日配额**（`RedisChannelQuotaControl`）：`limit:alarm:quota:{channelType}:{scene}:{shortTokenHash}:{yyyyMMdd}`，按机器人令牌摘要隔离配额且不暴露原始 token。

---

## 5. 进阶用法 / 扩展点

### 5.1 自定义告警渠道

实现 `AlarmChannel` 接口并注册为 Spring Bean，即可与内置钉钉、Lark 渠道并行接收全场景告警：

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
        // 将 AlarmMessage 渲染并推送至企业微信机器人
    }
}
```

### 5.2 覆盖默认 Bean

`AlarmAutoConfiguration` 与 `AlarmThreadConfig` 中的全部默认 Bean 均标注 `@ConditionalOnMissingBean`，支持按需替换：

- `AlarmFrequencyControl` / `ChannelQuotaControl`：自定义静默窗口或渠道配额存储策略
- `DingTalkTransport` / `LarkTransport`：替换底层传输实现（单测中可直接注入内存 lambda）
- `DingTalkAlarmChannel` / `LarkAlarmChannel` / `AlarmDispatcher` / `CodeExceptionNotify` / `LogErrorNotify` / `TableNotify` / `TableScan` / `globalExceptionExecutor`

---

## 6. 与其他模块协作

| 模块                 | 协作方式                                                                             |
|--------------------|----------------------------------------------------------------------------------|
| `ddf-common-core`  | 提供 `GlobalExceptionEvent`、`LogErrorEvent`、`EnvironmentHelper`、`GlobalAntMatcher` |
| `ddf-common-log4j` | `ErrorInterceptorAppender` 发布 `LogErrorEvent`，由 `LogErrorNotify` 消费              |
| `ddf-common-redis` | 可选依赖，存在时装配 `RedisAlarmFrequencyControl` 与 `RedisChannelQuotaControl`             |
| `ddf-common-mvc`   | `GlobalExceptionProcessor` 发布 `GlobalExceptionEvent`，由 `CodeExceptionNotify` 消费  |

---

## 7. FAQ

**Q1：未引入 Redis 或 Redis 故障时会怎样？**
未引入 Redis 时仅跳过静默窗口与配额 Bean，核心告警链路正常投递；运行期 Redis 异常或配置刷新异常时自动 fail-open 放行告警，避免丢失关键故障通知。

**Q2：`ignore-code-or-message-list` 的匹配规则是什么？**
对 `errorCode` 做精确匹配，对 `errorMessage` 做子串匹配（适配 `GlobalExceptionProcessor` 输出的多行堆栈），配置中的空白项会被自动忽略。

**Q3：日志告警发送失败打印 ERROR 日志会不会导致死循环？**
不会。`AlarmDispatcher` 在分发期间写入 MDC 标记 `ddf.alarm.dispatching=true`，`ddf-common-log4j` 的 `ErrorInterceptorAppender` 会自动跳过带该标记的日志以及 `com.ddf.boot.common.alarm.*` 下的日志。

**Q4：没有任何渠道启用时会怎样？**
`AlarmDispatcher.dispatch` 直接返回 `AlarmDispatchResult.skipped()`，且不会消耗静默窗口额度。

---

## 8. 参考

- 源码：`AlarmAutoConfiguration`、`AlarmDispatcher`、`AlarmMessage`、`AlarmChannel`、`AlarmProperties`
- 钉钉机器人文档：https://open.dingtalk.com/document/robots/custom-robot-access
- 飞书机器人文档：https://open.feishu.cn/document/ukTMukTMukTM/ucTM5YjL3ETO24yNxkjN
