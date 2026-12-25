# CLAUDE.md

## 模块简介

Log4j2 日志配置与错误事件拦截模块，提供异步日志、日志级别隔离，以及将 `ERROR`/`FATAL` 级别日志转为 Spring `LogErrorEvent` 发布的 `ErrorInterceptorAppender`。

## 核心组件

| 项                                                             | 说明                                                                                         |
|---------------------------------------------------------------|--------------------------------------------------------------------------------------------|
| `log4j2_demo.xml`                                             | Log4j2 异步与分级日志参考配置（含 `<ErrorInterceptor>` 与 `<Async name="AsyncError">` 示例）                |
| `com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender` | Log4j2 `@Plugin(name = "ErrorInterceptor")`，拦截 `ERROR` 及以上（含 `FATAL`）日志并发布 `LogErrorEvent` |

## 使用说明

### 1. 全局切换 Log4j2（推荐：配合 `ddf-common-log4j-bom`）

为避免底层原子模块（`core`/`mvc`/`redis` 等）阻断使用默认 Logback 的外部用户，各非日志原子模块均保持**日志实现中立**，不在子模块中散落排除 `spring-boot-starter-logging`。

希望全项目统一使用 Log4j2 时，在业务工程（或业务父 POM）的 `<dependencyManagement>` 中将 `ddf-common-log4j-bom` 放在 `ddf-common-dependency` / `spring-boot-dependencies` **之前**导入，再引入 `ddf-common-log4j`（或 `ddf-common-starter-web` / `ddf-common-starter-default`）：

```xml
<dependencyManagement>
    <dependencies>
        <!-- 1. 置于 ddf-common-dependency / spring-boot-dependencies 之前：一处全局排除所有 spring-boot-starter-* 传递的 Logback -->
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
    <dependency>
        <groupId>io.github.dongfangding</groupId>
        <artifactId>ddf-common-log4j</artifactId>
    </dependency>
    <!-- 后续无论再引入任何 ddf-common-* 或官方/第三方 spring-boot-starter-*（含 spring-boot-starter-test），均无需再写 <exclusion> -->
</dependencies>
```

> - 同样适用于 `<parent>` 为 `spring-boot-starter-parent` 的业务工程（子 POM `<dependencyManagement>` import 优先级高于父 POM）。
> - 若不想导入 `ddf-common-log4j-bom`，则需在每个直接依赖的 `spring-boot-starter-*` 上手动排除 `spring-boot-starter-logging`（否则易因 Maven 最短路径仲裁令 Logback 复活）。
> - 若极少数第三方库绕过 `spring-boot-starter` 直接依赖 `ch.qos.logback:logback-classic`，建议配合 `maven-enforcer-plugin` 的 `bannedDependencies` 在编译期拦截（详见 `README.zh-CN.md`）。

### 2. 异步配置

在启动脚本中添加：

```shell
-Dlog4j2.contextSelector=org.apache.logging.log4j.core.async.AsyncLoggerContextSelector
```

### 3. 日志错误联动告警

在 `log4j2.xml` 中挂载 `<ErrorInterceptor name="ErrorInterceptor">`（建议包裹 `<Async name="AsyncError" blocking="false">`）即可将 `ERROR`/`FATAL` 日志发布为 `ddf-common-core` 的 `LogErrorEvent`；当应用同时引入 `ddf-common-alarm` 时，`LogErrorNotify` 会自动监听并经统一 `AlarmDispatcher` 多渠道分发（未引入 `ddf-common-alarm` 时无监听开销）。

## 注意事项

1. **日志级别隔离**：使用 `ThresholdFilter` 实现按级别分流到独立文件。
2. **全局排除默认日志**：推荐通过 `ddf-common-log4j-bom`（置于 `ddf-common-dependency` / `spring-boot-dependencies` 之前）一次性全局排除 `spring-boot-starter-logging`，无需在各业务依赖中逐一手动排除；核验命令：`mvn dependency:tree -Dincludes=org.springframework.boot:spring-boot-starter-logging,ch.qos.logback,org.springframework.boot:spring-boot-starter-log4j2,org.apache.logging.log4j`。
3. **多层防递归保护**：`ErrorInterceptorAppender` 在 `append` 期间同时设置 `PUBLISHING` `ThreadLocal` 与 Log4j2 `ThreadContext`（`ddf.alarm.dispatching=true`），阻断同步及 `<Async>`/`<asyncRoot>` 跨线程自激循环；同时自动跳过包含 `"全局异常捕获到请求异常"` / `"全局异常捕获到告警异常"` 的日志及 `ALARM_FILE`、`com.ddf.boot.common.alarm.*`、`com.ddf.boot.common.log4j.*` 的日志。
4. **启动期零开销与堆栈上限**：Spring 容器未激活前直接短路返回（不格式化堆栈或解析主机/应用名）；容器激活后缓存应用名（含空值）；异常堆栈默认截断上限为 `16,384` 字符（不拆分 UTF-16 代理对）。
