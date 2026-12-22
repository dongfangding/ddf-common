# CLAUDE.md

## 模块简介

Log4j2 日志配置与错误事件拦截模块，提供异步日志、日志级别隔离，以及将 `ERROR`/`FATAL` 级别日志转为 Spring `LogErrorEvent` 发布的 `ErrorInterceptorAppender`。

## 核心组件

| 项 | 说明 |
|---|---|
| `log4j2_demo.xml` | Log4j2 异步与分级日志参考配置（含 `<ErrorInterceptor>` 与 `<Async name="AsyncError">` 示例） |
| `com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender` | Log4j2 `@Plugin(name = "ErrorInterceptor")`，拦截 `ERROR` 及以上（含 `FATAL`）日志并发布 `LogErrorEvent` |

## 使用说明

### 引入依赖

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-log4j</artifactId>
</dependency>
```

### 异步配置

在启动脚本中添加：

```shell
-Dlog4j2.contextSelector=org.apache.logging.log4j.core.async.AsyncLoggerContextSelector
```

### 日志错误联动告警

在 `log4j2.xml` 中挂载 `<ErrorInterceptor name="ErrorInterceptor">`（建议包裹 `<Async name="AsyncError" blocking="false">`）即可将 `ERROR`/`FATAL` 日志发布为 `ddf-common-core` 的 `LogErrorEvent`；当应用同时引入 `ddf-common-alarm` 时，`LogErrorNotify` 会自动监听并经统一 `AlarmDispatcher` 多渠道分发（未引入 `ddf-common-alarm` 时无监听开销）。

## 注意事项

1. **日志级别隔离**：使用 `ThresholdFilter` 实现按级别分流到独立文件。
2. **排除默认日志**：Web 项目若直接依赖 `spring-boot-starter-web`，需排除 `spring-boot-starter-logging`。
3. **多层防递归保护**：`ErrorInterceptorAppender` 在 `append` 期间同时设置 `PUBLISHING` `ThreadLocal` 与 Log4j2 `ThreadContext`（`ddf.alarm.dispatching=true`），阻断同步及 `<Async>`/`<asyncRoot>` 跨线程自激循环；同时自动跳过包含 `"全局异常捕获到请求异常"` / `"全局异常捕获到告警异常"` 的日志及 `ALARM_FILE`、`com.ddf.boot.common.alarm.*`、`com.ddf.boot.common.log4j.*` 的日志。
4. **启动期零开销与堆栈上限**：Spring 容器未激活前直接短路返回（不格式化堆栈或解析主机/应用名）；容器激活后缓存应用名（含空值）；异常堆栈默认截断上限为 `16,384` 字符（不拆分 UTF-16 代理对）。
