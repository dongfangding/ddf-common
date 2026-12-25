# `master-features` 分支实质性行为变更与破坏性改动记录

> 本文档记录 `master-features` 分支相对 `HEAD` 的实质性行为变更、公开 API 移除/签名变更、Redis Key/协议格式调整及灰度发布注意事项，用于下游业务升级评估与迁移对照。

---

## 1. `ddf-common-alarm` & `ddf-common-log4j`

### 1.1 公开类删除与 SPI 签名变更（破坏性）

- **删除的公开类**：
    - `com.ddf.boot.common.alarm.util.DingTalkUtil`
    - `com.ddf.boot.common.alarm.util.LarkUtil`
    - `com.ddf.boot.common.alarm.enums.LarkAlarmLevelEnum`
    - `com.ddf.boot.common.alarm.model.LarkContentRequest`
    - `com.ddf.boot.common.alarm.rule.log4j.ErrorInterceptorAppender`
- **接口与模型签名变更**：
    - `AlarmChannel.isEnabled()` 变更为 `isEnabled(AlarmScene scene, String routeKey)`。
    - `AlarmFrequencyControl.tryAcquire(String alarmKey)` 变更为 `tryAcquire(String alarmKey, Duration silenceWindow)`。
    - `AlarmMessage` 重构为不可变 `@Value @Builder` 对象，新增 `scene`/`level`/`routeKey`/`overview`/`sections`/`atAll`/`dedupKey`/`silenceDuration` 字段及 `of(...)` 工厂方法，移除无参/双参构造器与所有 setter。
    - `CodeExceptionNotify`、`TableNotifyImpl` 构造器改为依赖统一分发器 `AlarmDispatcher`。
    - 默认传输层失败时由仅打 `log.error` 改为抛出 `AlarmSendException`。

### 1.2 Log4j2 错误日志告警链路迁移（破坏性 / 配置变更）

- `ddf-common-alarm/pom.xml` 移除 `ddf-common-log4j` 依赖并将 `ddf-common-redis` 调整为 `<optional>true</optional>`；`ddf-common-log4j/pom.xml` 从 `ddf-common-core` 排除 `spring-boot-starter-logging` 避免与 Log4j2 桥接冲突；`ErrorInterceptorAppender` 迁移至 `ddf-common-log4j`（新包名 `com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender`）。
- 新 Appender 不再直连 Redis/Lark 发送纯文本，改为向 Spring 容器发布 `LogErrorEvent`（覆盖 `Level.ERROR` 及 `Level.FATAL`、排除 `OFF`，在默认发布路径先校验 Spring 容器已激活后再执行堆栈格式化与主机/应用名解析，堆栈截断至 `16_384` 字符；使用 `ThreadLocal` + Log4j2 `ThreadContext` `ddf.alarm.dispatching=true` 防护 `<Async>` 跨线程重入），由 `ddf-common-alarm` 的 `LogErrorNotify` 监听并经 `AlarmDispatcher` 全渠道扇出（Lark 改为 `post` 富文本）。
- 默认日志告警静默窗口由 1 秒延长至 60 秒（`customizer.infra.alarm.log-error-silence-duration`），新增总开关 `customizer.infra.alarm.log-error-enabled`（默认 `true`）。
- **升级注意**：若 `log4j2.xml` 显式配置了旧 `packages="com.ddf.boot.common.alarm.rule.log4j"`，或应用未同时引入 `ddf-common-log4j` 与 `ddf-common-alarm`，日志告警将失效。

### 1.3 Redis Key 变更、传输层保护与告警范围调整（灰度兼容注意）

- `AlarmRedisKeyEnum` 移除 `DING_TALK_DAILY_LIMIT`（原 `limit:alarm:ding_talk:{yyyyMMdd}`），新增 `ALARM_SILENCE_WINDOW`（`alarm:silence:%s`，原硬编码 `alarm:frequency:{key}` 固定 5 分钟）与 `CHANNEL_DAILY_QUOTA`（`limit:alarm:quota:%s:%s`）；`RedisAlarmFrequencyControl` 对自定义 `dedupKey` 自动附加 `{applicationName}:` 命名空间隔离。
- 钉钉每日配额现按渠道+场景+机器人摘要独立计数（Redis 异常时 fail-open 放行），且**分表巡检告警（`TableNotifyImpl`）现已纳入每日配额与 UTF-8 字节预算截断保护**（钉钉/飞书按 UTF-8 字节截断且不拆分 UTF-16 代理对，JDBC URL 自动脱敏 `user:pass@` 凭据），Lark 侧表不存在/自动建表通知升级为 `interactive` 卡片；新增 `customizer.infra.alarm.biz-resource-mapping-code` 允许为业务资源告警指定 `mappingException` 中的 `mappingCode`（未配置时走 `bizResource`，不再被 `mappingException[applicationName]` 误劫持）。
- `DingTalkTransport` 暂留 `alibaba-dingtalk-service-sdk`（显式关闭 `TaobaoLogger` 并配置 5s 连接 / 10s 读取超时，且显式校验 `Long.valueOf(0L).equals(rsp.getErrcode())`），钉钉与飞书传输层均对错误响应体与 URL `userInfo` 执行脱敏并截断至 500 字符；`AlarmProperties` 等 4 个 `@ConfigurationProperties` 移除冗余 `@RefreshScope` 以支持无 `spring-cloud-context` 独立启动。
- `CodeExceptionNotify` 开始实际生效 `ExceptionAlarmProperties.ignoreUrlList`（支持 Ant 路径匹配）与 `ignoreCodeOrMessageList`（`errorCode` 精确匹配、`errorMessage` 子串匹配，跳过空白配置项）。
- **灰度影响**：新旧实例混跑期间静默窗口键与配额键互不共享。

---

## 2. `ddf-common-api`

### 2.1 `DateUtils` 公开 API 与行为语义变更（破坏性）

- **删除**：常量 `DAY_MONTH_FORMATTER`、`MONTH_FORMATTER`、`DATE_TIME`；方法 `getStartOfDay(Date)`、`getEndOfDay(Date)`。
- **重命名 / 签名变更**：`date2CnLocalDateTime(Date)` 重命名为 `date2LocalDateTime(Date)`；`getMonthFirstDate`、`getMonthLastDate`、`getZodiac`、`getAge`、`nextWeekFirstDay`~`nextYearEndDay`、`getWeekEnd`、`getMonthEnd` 参数或返回值从 `Date`/`LocalDateTime` 变更为 `LocalDate`；`getMillionsOfHourMinute` 参数改为 `LocalDateTime`。
- **语义变更**：
    - 新增支持通过 `-Dcustomizer.infra.date.zone-id` 配置全局时区（默认 `Asia/Shanghai`），所有自然日/周/月计算统一基于 `CLOCK` 与 `GLOBAL_ZONE_ID`（不再隐式使用 JVM 默认时区）。
    - `getMonthFirstSecondsByDayFormatter` / `getDayFirstSecondsByDayFormatter` / `getDayLastSecondsByDayFormatter` 改为严格日期解析，非法日历日（如 `20240231`）不再静默纠偏，统一抛出 `BusinessException(PARAM_ERROR)`。
    - `currentYearWeek` 由 `WeekFields.of(Locale.CHINA)` 改为 `WeekFields.ISO`（周一为首日、首周最少 4 天），周日与跨年首周计算结果可能变化。
    - `getAge` 对未来生日返回负数而非绝对值。

### 2.2 新增 `NetUtils` 统一缓存本机 IP

- 新增 `com.ddf.boot.common.api.util.NetUtils`（提供 `getLocalHostAddress()`、`getLocalHostAddress(String fallback)`、`getLocalAddress(int port)`），采用单飞同步惰性解析、成功缓存与 30 秒失败退避冷却并覆盖全库各模块（`log4j`、`mvc`、`websocket`、`mqtt`、`ons`、`stomp`、`zookeeper`），消除热路径与日志线程重复触发 DNS/网卡解析的风险。

---

## 3. `ddf-common-core`、`ddf-common-data-mysql-starter`、`ddf-common-authentication`、`ddf-common-redis`

### 3.0 `PageUtil` PageHelper 重载迁移与 `ddf-common-core` 去数据库依赖（破坏性）

- **`ddf-common-core` 彻底移除 `pagehelper-spring-boot-starter` 依赖**（消除纯核心与 Web Starter 的 JDBC/HikariCP/MyBatis 传递污染），并将 `PageUtil` 中 4 个依赖 PageHelper 的 `startPage(...)` 重载迁移至 `ddf-common-data-mysql-starter` 的 `com.ddf.boot.common.data.mysql.util.PageHelperUtil`（`ddf-common-data-mysql-starter` 同步引入 `pagehelper-spring-boot-starter`）。
- `PageUtil` 仅保留不依赖 PageHelper 的纯对象分页构造与转换工具方法；下游若调用原 `PageUtil.startPage(...)`，需引入 `ddf-common-data-mysql-starter` 并改用 `PageHelperUtil.startPage(...)`。
- `PreconditionUtil` 修复静态初始化时提前关闭 `ValidatorFactory` 的缺陷，改为常驻单例工厂复用。

### 3.1 `SecureUtil` 无状态化与 `GlobalCrypto` 引入（破坏性）

- `SecureUtil` 改为 `public final class` 纯无状态密码学工具类：移除 `aesEncryptHex(String)` 与 `aesDecryptStr(String)`，其余 8 个 RSA 方法均改为必须显式传入密钥的双参签名；空白 `secret`/`key` 或 `aesCbcDecryptStr` 传入 `null` 数据主动抛异常。
- 全局配置密钥加解密迁移至 `CoreAutoConfiguration` 自动装配的 `GlobalCrypto` Bean（支持 `@RefreshScope` 动态热刷新）。
- `DefaultTokenGenerator` 构造函数变更为 `(GlobalCrypto, @Nullable TokenCache, @Nullable ApplicationEventPublisher)`；`checkToken` 在 `userClaim` 为空或 `userId` 为空白时改抛 `UnauthorizedException(ILLEGAL_TOKEN)`。

### 3.2 `IdsUtil` 与 `LocalIdGenerator`

- `CoreAutoConfiguration` 新增自动装配 `LocalIdGenerator` Bean（支持 `@RefreshScope`）。
- `IdsUtil` 改为 `public final class` 并动态委托 `LocalIdGenerator`；无 Spring 容器或无 Bean 时的默认回退节点坐标由 `(0, 0)` 变更为 `(1, 1)`。

### 3.3 `AuthenticateTokenFilter` 与 `AuthenticationWebConfiguration`

- `ddf-common-authentication` 将强依赖 `ddf-common-redis` 替换为轻量的 `spring-boot-starter-data-redis`。
- `AuthenticationWebConfiguration#addInterceptors` 开始实际遵循 `customizer.infra.authentication.auto-register-filter` 配置（设为 `false` 时跳过自动注册，默认 `true`）。
- `AuthenticateTokenFilter` 构造器由 5 参扩展为 7 参（保留 5 参兼容构造器，新增 `RequestSignatureVerifier` 与 `LocalIdGenerator`）。
- `userClaimService.beforeTokenVerify` 返回非成功 `ResponseData` 时不再被忽略，改为直接写回 JSON 响应并短路拦截；`Content-Type` 匹配收紧为拒绝通配 `MediaType`（`*/*`），非法 JSON 请求体统一映射为 `BusinessException(ILLEGAL_REQUEST)`。
- `signEnabled=false` 时不再提前读取 body/参数；缺失网关 `trace_id_from_gateway` 请求头时，MDC 自动回退写入服务端生成的 `traceId`。

### 3.4 `ApplicationNamedKeyGenerator` 与 `RedisTemplateHelper`

- `ApplicationNamedKeyGenerator` 由首次调用静态冻结 `spring.application.name` 改为每次动态读取，消除 Spring 容器就绪前永久锁死为 `"unknown"` 的问题；空白应用名统一回退 `"unknown"`；新增 `genKeyWithApp(String, String...)`。
- `RedisTemplateHelper` 统一采用轻量 `IllegalArgumentException` 参数校验（`scoreFactory > 0 && (scoreFactory == 1 || scoreFactory % 10 == 0)`，补齐 ZSet 排行与限流参数校验；`RateLimitRequest` / `LeakyBucketRateLimitRequest` Builder 不再将空白/空 key 拼接为 `"rate_limit:null"`），并在 `leakyBucketRateLimitAcquire` 引入有界本地配置快照缓存（上限 10000）降低稳态 RTT 与并发 `setRate` 重置风险；`ddf-common-redis` 显式补齐 `caffeine` 依赖。

---

## 4. `ddf-common-captcha`

### 4.1 公开 SPI / 类移除与构造变更（破坏性）

- **删除的公开类**：`CaptchaProducer`、`CaptchaProducerConfiguration`、`TextCaptchaProducer`、`CacheAdapter`。
- 替换为对称策略接口 `CaptchaHandler`（内置 `TextCaptchaHandler`、`MathCaptchaHandler`、`AjCaptchaHandler`）和存储接口 `CaptchaStorage`（默认 `RedisCaptchaStorage`）。
- `CaptchaHelper` 构造器由 7 参改为 5 参，移除 `generateMath()` 与 `generateAjCaptcha(CaptchaTypeEnum)`；`generate(null)` 或 `captchaType == null` 默认回退 `CaptchaType.MATH`；未注册对应 `CaptchaHandler` 时抛 `IllegalArgumentException`。
- `AnJiCaptchaCacheService` 改为依赖 `StringRedisTemplate`（移除对 `RedisCommandHelper` 的依赖）。

### 4.2 Redis Key 前缀与校验安全性变更（灰度兼容注意）

- `CaptchaStorage.CAPTCHA_KEY_PREFIX` 由 `"RUNNING:CAPTCHA:"`（拼接产生双冒号 `RUNNING:CAPTCHA::<id>`）修正为 `"RUNNING:CAPTCHA"`（单冒号 `RUNNING:CAPTCHA:<id>`），并修复 `RedisCaptchaStorage` 校验凭证双前缀拼接问题。
- 图形/数学验证码校验通过后立即单次消费删除防重放，`TextCaptchaHandler` 统一按小写不区分大小写规范化比对；`LocalCaptchaStorage` 增加容量上限与过期清理；`CaptchaAutoConfiguration` / `AjCaptchaAutoConfiguration` 修复装配顺序与无 Redis 条件保护。
- **灰度影响**：新旧版本混跑窗口（默认 TTL 300s）内，旧节点生成的二次校验凭证在新节点执行 `serverSecondCheck`（或反之）会校验失败。

---

## 5. `ddf-common-ids-service`

### 5.1 类删除、依赖显式化与构造/生命周期变更（破坏性）

- **删除的公开类**：`SnowflakeService`、`ApplicationContextUtil`；显式在 `ddf-common-ids-service/pom.xml` 声明 `org.mybatis:mybatis`（不再依赖 `core -> pagehelper` 传递）。
- `IdsApiImpl` 构造函数改为 `(IdsProperties, @Nullable IDGen, IdGenRegistry)`。
- `SegmentIDGenImpl` 与 `SnowflakeIDGenImpl` 构造器**不再隐式执行 `init()`**，改为由 `IdsServiceAutoConfiguration` 通过 `initMethod = "init"` / `destroyMethod = "destroy"` 管理；手动 `new` 的调用方必须显式调用 `init()`。
- 新增 `WorkerIdAssigner` SPI（默认 `ZkWorkerIdAssigner`，ZK 初始化失败由 `IllegalArgumentException` 改为 `IllegalStateException` 且清理 Curator/定时任务资源）；`SnowflakeIDGenImpl` 默认时钟切换为 `DateUtils.CLOCK` 并收紧 `workerId` 范围与时钟回拨校验；`SegmentIDGenImpl` 修复并发 `updateCacheFromDb` 序列化与 `destroy` 后状态隔离。
- 关闭雪花或号段模式调用对应 API 时，由 `NullPointerException` / `IllegalStateException` 统一改为抛出 `BusinessException`（`IDS_009` / `IDS_005`）。
- `IDGen` 新增 `default boolean supports(String key)`，`IdGenRegistry` 改按 `supports(key)` 路由。

---

## 6. `ddf-common-limit`

### 6.1 SPI / 构造、装配顺序与事件源变更（破坏性）

- `RateLimitAlgorithm.tryAcquire(String key, int max, int rate)` 签名变更为 `tryAcquire(RateLimitContext context)`。
- `RateLimitAspect` 构造器由 5 参缩减为单参 `RateLimitAspect(RateLimitExecutor)` 并添加 `@Order(Ordered.HIGHEST_PRECEDENCE + 20)`（确保位于 `RequestSignAspect` `+10` 之后）；`RateLimitRegistrar` 新增注册 `rateLimitExecutor` Bean；`RateLimitTriggeredEvent.getSource()` 由 `RateLimitAspect` 变更为 `RateLimitExecutor`。
- `LimitAutoConfiguration` 升级为 `@AutoConfiguration(afterName = "...RedisCustomizeAutoConfiguration")` 并受 `@ConditionalOnBean(RedisTemplateHelper.class)` 保护，默认注册 `tokenBucket`、`slidingWindow` 与 `leakyBucket` 算法 Bean。
- `RateLimitAlgorithm` 新增默认方法 `isNotControlled(int max, int rate)` 由各算法自行判定；为避免多算法组合或切换导致 Redis Key 数据结构冲突，非默认 `tokenBucket` 算法在构造限流 Key 时自动追加 `:<algorithm>` 及窗口/速率命名空间隔离段。

### 6.2 表达式安全收紧与规则执行语义变化

- `@RateLimit(condition = ...)` 由 `StandardEvaluationContext` 收紧为 `SimpleEvaluationContext.forReadOnlyDataBinding()` 并缓存 `Expression`：**存量表达式中若包含方法调用（如 `.equals()`、`.startsWith()`、`.isEmpty()`、`T(...)` 等），升级后将抛出 `SpelEvaluationException`**。
- 方法级 `@RateLimit` 未指定 `max`（默认 `0`）时，开始回退使用全局 `@EnableRateLimit(max > 0)` 配置。
- `@MultiRateLimit` 中前序规则未控制（`NOT_CONTROL`）时改为 `continue` 跳过当前规则而非 `return` 短路后续规则。
- `cloudRefresh = true` 改为请求级局部快照，不再原地修改容器中单例 `RateLimitProperties` Bean。

---

## 7. `ddf-common-mvc` & `ddf-common-stomp`

### 7.1 响应体消息转换器恢复 Spring Boot 默认行为

- `CoreWebConfig` 移除 `configureMessageConverters` 覆盖（不再强制首位插入独立 `new MappingJackson2HttpMessageConverter()`）；`ddf-common-mvc` 显式声明轻量 `org.springframework:spring-tx`（不引入 JDBC/HikariCP/MyBatis）以支撑 `@EnableTransactionManagement` 与 `DuplicateKeyException`。
- **影响**：返回原生 `String` 的接口改由 `StringHttpMessageConverter` 输出纯文本（不再加 JSON 引号），JSON 序列化开始遵循 `spring.jackson.*` 与自定义 `ObjectMapper` Bean；自定义 `ResponseBodyAdvice` 需确认对 `String` 返回值的兼容性。

### 7.2 `AccessFilterChain` 删除与 `@RequestSign` 独立化（破坏性）

- **删除的公开类**：`AccessFilterChain`、`RequestSignAccessFilterChain`。
- `AccessLogAspect` 移除过滤链依赖，构造参数由 4 个缩减为 3 个。
- `MvcAutoConfiguration` 默认注册独立切面 `RequestSignAspect`（`@Order(Ordered.HIGHEST_PRECEDENCE + 10)`），`@RequestSign` 新增 `ElementType.TYPE` 类级标注与方法级豁免属性 `ignore = true`，不再依赖 `@EnableLogAspect`/`@Log`（此前仅标 `@RequestSign` 未配 `@Log` 的接口升级后将立即生效验签）。
- **验签语义加固（行为变更）**：无参或全不可序列化参数接口改为 fail-closed 拒绝（不再静默放行）；普通 POJO 参数经 JSON 归一化平铺后参与签名，`BaseSign` 与额外业务参数一并合并验签；开启 `nonce=true` 时先校验纯整数时间戳再校验签名。

### 7.3 全局异常处理与国际化解耦

- 新增 `GlobalExceptionProcessor`、`I18nMessageResolver` 自动装配 Bean（`MvcAutoConfiguration` 补齐 `@ConditionalOnMissingBean` 与 `getIfUnique()` 防多候选冲突）；`AbstractExceptionHandler` 退化为薄外壳并保留 `takeOverException` `errorCode` 透传，`GlobalExceptionEvent.source` 变更为 `GlobalExceptionProcessor`。
- `MessageSourceUtil` 改为 `final` 并私有化构造，请求语言头键名修正为 `"language"`（原枚举名 `"LANGUAGE"`）；未配置 `MessageSource` 时改为返回格式化后的 `defaultMessage` 而非 `""` 并缓存回退逻辑。
- 开启 `maskErrorDetails = true` 时同步屏蔽异常响应中的 `formatParams` 与 `extra` 防止内部明细泄漏；非数字 `version_code` 请求头由抛 `NumberFormatException` 改为容错降级为 `0`。
- **移除异常码映射 HTTP 状态码功能（破坏性）**：删除 `GlobalProperties.exceptionCodeToResponseStatus` 配置项与 `GlobalExceptionProcessor.applyResponseStatus` 方法，全局异常处理不再将业务异常码映射覆盖为 HTTP 状态码。

### 7.4 `ddf-common-stomp` 跨实例广播依赖与命名空间变更（破坏性 / 灰度注意）

- `ddf-common-stomp` 显式强依赖 `ddf-common-redis`，`StompMessageHelper` 与 `StompWebSocketConfig` 改为必选注入 `RedissonClient`（移除 `ObjectProvider<RedissonClient>` 可选降级分支）。
- 跨实例 Redis Pub/Sub 广播 Topic 由全局共享字面量迁移为 `ApplicationNamedKeyGenerator.genKey(StompRedisKeyEnum.BROADCAST.getKey())`（`{applicationName}:stomp:broadcast`），并以 `instanceId`（`host:uuid`）实现广播回环去重；新旧实例混跑期间广播 Topic 不互通。

---

## 8. `ddf-common-third-party` & `ddf-common-script`

### 8.1 OSS / 阿里云短信密钥解密时机与并发安全变更

- `ddf-common-third-party` 保留维护并显式依赖 `ddf-common-core`；`OssProperties.afterPropertiesSet()` 与 `AliYunSmsProperties.afterPropertiesSet()` 不再自动解密，改为在 `ExtAutoConfiguration` / `OssBeanAutoConfiguration` 创建客户端 Bean 时调用 `decryptSecretsIfNeeded(GlobalCrypto)`。
- `OssProperties` / `AliYunSmsProperties` 解密改为同步锁下原子解密与赋值，隐藏 `volatile boolean decrypted` 状态标志（不暴露至 Lombok `@Data` getter/setter/`toString`/`equals`/`hashCode`）；`OssBeanAutoConfiguration` 补齐 `@Configuration(proxyBeanMethods = false)` 与 `@ConditionalOnMissingBean`。
- **迁移注意**：若业务代码直接注入 `OssProperties`/`AliYunSmsProperties` 读取 AK/SK 或覆盖了默认 `AliYunSmsHelper` 且未主动触发解密，将读到密文。

### 8.2 JavaFX 文件工具箱新增面板

- `DedupApplication` 左侧导航新增第 6 项「iOS 迁移专用」（`IosMigrationPanel` + `IosMigrationService`），支持符号链接/目录联接跳过、跨盘迁移完整性校验与取消/忙碌状态机保护。

---

## 9. `ddf-common-websocket`

### 9.1 核心类删除、移除 MyBatis 耦合与 Bean 拆分（破坏性）

- **删除的公开类 / 方法**：`WebsocketSessionStorage`、`CmdAction`、`CmdStrategyHelper`、`Message.unSign(String)`、`ChannelTransferMapper`。
- `WebSocketConfig` 移除 `@MapperScan` 且 `ddf-common-websocket/pom.xml` 移除 `mybatis-spring`，解除纯 WebSocket 模块对 MyBatis 的误绑定，同时补齐 `@ConditionalOnMissingBean` 与 `@Qualifier` 精确装配。
- 职责拆分为 3 个 Spring 托管 Bean：`WsSessionRegistry`、`PendingRequestTracker`、`CmdDispatcher`（事务与 DB 日志持久化故障与响应下发隔离）。
- `WebSocketConfig`、`DefaultWebSocketHandler`、`DefaultHandshakeInterceptor`、`HandlerMessageServiceImpl`、`RSAEncryptProcessor`、`RedirectCmdListener`、`WsMessageServiceImpl`、`RemoveOfflineKeyListener` 构造器签名均已变更。

### 9.2 加解密 Bean 命名与密钥源变更（破坏性）

- `WebSocketConfig` 将 `RSAEncryptProcessor` 显式注册为 `@Bean({"RSAEncryptProcessor", "rsaEncryptProcessor"})`，并通过 `ListableBeanFactory` 展开 Bean 别名解析，兼顾 `WebSocketProperties.secretBeanName` 新默认值与存量 `rsaEncryptProcessor` 配置。
- 入站消息解密改为走 `EncryptProcessor.decryptMessage(...)`（默认实现 fail-closed 抛出 `UnsupportedOperationException`，自定义实现开启 `messageSecret=true` 时必须显式覆写），默认 `RSAEncryptProcessor` 出入站统一使用 `WebSocketProperties` 自身密钥对（不再使用 `core` 模块全局 RSA 密钥），对端客户端必须切换对应公钥。

### 9.3 集群在线表 Redis Hash 格式与连接生命周期加固（灰度兼容注意）

- `CacheKeyEnum.AUTH_PRINCIPAL_MONITOR` 格式由 5 段 `{host}:{port}:{loginType}:{accessKeyId}:{authCode}` 变更为与节点解耦的 3 段 `{loginType}:{accessKeyId}:{authCode}`，上线写入升级为原子 Lua 脚本 `CONDITIONAL_ACTIVE_HSET_SCRIPT`，独立区分 `onlineTime` 与 `statusChangeTime`，离线/停机清理（`RemoveOfflineKeyListener`）增加容器过滤、`AtomicBoolean` 防重入、`pcall(cjson.decode)` 容错与活连接保护。
- `WsSessionRegistry` 补齐 `sessionMap` 连接关闭清理与 `isSocketSessionOn` 状态校验；`WsMessageServiceImpl` 阻断本机自转发死循环并在转发失败时向 `RETURN_MESSAGE_TOPIC` 回发失败响应；`RedirectCmdListener` 改为异步线程池分发并增加 JSON 异常捕获。
- **灰度影响**：滚动升级过渡期新旧版本节点在 `auth_principal_server_monitor` 中的 Hash Field 互不可见，建议升级时配合停机窗口或清空旧在线表。
- 同步指令等待机制由 `Thread.sleep(50)` 轮询升级为 `CompletableFuture` 精确唤醒，并修正了 `PING` 指令响应过滤判断。

---

## 10. 构建体系、POM 依赖治理与发版配置（破坏性 / 接入变更）

### 10.1 版本与发布 Profile

- `ddf-common-parent` 全局版本 `<revision>` 升级为 `boot3.5.16-2026.2-SNAPSHOT`（Spring Boot `3.5.16`），Maven Central 发布 Profile `<id>` 由 `central` 统一为 `release`（使用 `mvn -Prelease clean deploy`）。
- 根 `pom.xml` 移除 `maven-surefire-plugin` 的 `<testFailureIgnore>true</testFailureIgnore>`（单测失败立即阻断构建）并清理未使用的 `maven-site-plugin` / `maven-surefire-report-plugin`。

### 10.2 BOM 与公开模块边界收敛

- 新增可选纯 POM 模块 **`ddf-common-log4j-bom`**（直接继承 `ddf-common-parent`，公开发布至 Maven Central）：通过 `<dependencyManagement>` 覆盖 `org.springframework.boot:spring-boot-starter` 一次性全局排除 `spring-boot-starter-logging`；业务方在 `ddf-common-dependency` / `spring-boot-dependencies` 之前导入即可零手工 `<exclusion>` 全面使用 Log4j2，同时同步移除 `ddf-common-api` 与 `ddf-common-es` 中零散的 `logging` 排除，让所有非日志原子模块保持彻底日志实现中立、不阻断默认 Logback 用户。
- Maven Central 排除发布清单（`excludeArtifacts`）包含 8 个专用/内部模块：`ddf-common-script`、`ddf-common-netty-broker`、`ddf-common-zookeeper`、`ddf-common-websocket`、`ddf-common-mongo`、`ddf-common-third-party`、`ddf-common-es`、`ddf-common-vps`；`ddf-common-dependency` BOM 同步移除上述 8 个模块坐标，仅管理公开发布至 Maven Central 的模块。
- `ddf-common-dependency` 移除 `spring-cloud-context`（业务方按需引入）并将 `org.mybatis:mybatis-spring` 替换为 `org.mybatis:mybatis:3.5.17`。

### 10.3 模块依赖精准化

- **`ddf-common-starter-web`**：显式包含 `ddf-common-authentication`（同时聚合 `mvc`/`core`/`api`），不含 PageHelper / JDBC / MyBatis。
- **`ddf-common-distributed-lock`**：`org.redisson:redisson` 改为 `<optional>true</optional>`，`RedisLockConfiguration` 增加 `@ConditionalOnBean(RedissonClient.class)`，仅用 ZK 锁时不再被迫引入 Redisson。
- **`ddf-common-s3`**：补齐非可选 `spring-boot-starter`，`S3AutoConfiguration` 升级为 `@AutoConfiguration`。
- **`ddf-common-ons` & `ddf-common-vps`**：`spring-boot-starter-web` 改为 `<optional>true</optional>`，`OnsConsoleController` 增加 `@ConditionalOnWebApplication`，非 Web 服务引入不再拉起内嵌容器。
- **全仓模块**：`lombok` 统一为 `<scope>provided</scope>`；`ddf-common-mqtt-client` 对齐 `<version>${revision}</version>`。
