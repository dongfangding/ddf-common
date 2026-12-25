# `master-features` 工作区代码审核与修复留档

> **后续更新说明（2026-12-22）**：本分支于 2026-12-22 完成第二轮全仓 35 模块深度复审与全面修复（含 POM 依赖治理、`ddf-common-core` 移除 `pagehelper`、`ddf-common-starter-web` 补回 `ddf-common-authentication`、`ddf-common-stomp` 强依赖 `ddf-common-redis`，以及决定**保留并完成 `ddf-common-third-party` 修复与单测**，并已将 `out/` 补入 `.gitignore`）。下文为 2026-12-16 首轮留档快照，最新完整变更请以 [master-features.md](./master-features.md) 为准。

- **日期**：2026-12-16
- **分支 / 基准**：`master-features`（相对 `HEAD` `8be695c2` 的未提交改动）
- **审核范围**：全仓库 17 个有改动模块（跳过历史误提交清理的 1025 个 `D:\maven_repository/...` 文件与未跟踪构建产物 `out/`）
- **决策记录**：
    - **H-1（`ddf-common-alarm`）**：按确认方案保留 `BIZ_RESOURCE` 复用 `mappingException` 的能力，取消空 `routeKey` 默认回退 `applicationName` 的行为，并新增可配置 `mappingCode`（`customizer.infra.alarm.biz-resource-mapping-code`）。
    - **`ddf-common-third-party`（H-11、H-12）**：按指示跳过修复，后续删除该模块。
    - **其余 Critical / High / Medium / Low 及文档漂移项**：全部修复并补齐纯内存单元测试。
- **验证结果**：13 个修改模块同 reactor 全量执行 `mvn -Dmaven.repo.local=/mnt/d/maven_repository -pl ... test`，**共 708 项测试，0 Failures / 0 Errors / 0 Skipped**。

---

## 一、全量验证明细（按模块）

| 模块                          |     单测数 | 结果           |
|-----------------------------|--------:|--------------|
| `ddf-common-api`            |     167 | PASS         |
| `ddf-common-core`           |     219 | PASS         |
| `ddf-common-mvc`            |      56 | PASS         |
| `ddf-common-redis`          |      45 | PASS         |
| `ddf-common-authentication` |      24 | PASS         |
| `ddf-common-alarm`          |      67 | PASS         |
| `ddf-common-log4j`          |       8 | PASS         |
| `ddf-common-limit`          |      27 | PASS         |
| `ddf-common-captcha`        |      18 | PASS         |
| `ddf-common-ids-service`    |      21 | PASS         |
| `ddf-common-websocket`      |      48 | PASS         |
| `ddf-common-script`         |       6 | PASS         |
| `ddf-common-stomp`          |       2 | PASS         |
| **合计（13 模块）**               | **708** | **ALL PASS** |

---

## 二、审核问题与修复对照清单（供逐项 Review）

> 复核建议：可结合 `git diff` 按模块逐项核对以下条目，勾选 `[x]` 完成人工 Review。

### 1. `ddf-common-captcha`

- [ ] **[C-1 / 已修复] 行为验证码自动配置排序缺陷导致真实环境 NPE**
    - **原问题**：`AjCaptchaAutoConfiguration` 仅标 `@Configuration` 未声明晚于 `RedisAutoConfiguration`，字母序靠前导致 `@ConditionalOnBean(StringRedisTemplate.class)` 判定为 false；`@Import` 类上的 `@AutoConfigureBefore` 无效；`CaptchaService` 初始化早于 Redis 缓存桥接会触发无参 SPI 空指针。
    - **修复**：
        - `AjCaptchaAutoConfiguration` 改为 `@AutoConfiguration(afterName = "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration")`。
        - 移除 `AjCaptchaStorageAutoConfiguration` 上无效的 `@AutoConfigureBefore`。
        - `AjCaptchaServiceAutoConfiguration#captchaService` 与 `otherCaptchaService` 注入 `ObjectProvider<CaptchaCacheService>`，在 `CaptchaServiceFactory.getInstance(config)` 前先调用 `ifAvailable(...)` 确保 Redis 缓存桥接完成注册。
    - **测试**：`CaptchaAutoConfigurationTest` 新增真实排序测试（`AutoConfigurations.of(AjCaptchaAutoConfiguration.class, RedisAutoConfiguration.class)`）。

- [ ] **[M-17 / 已修复] 二次校验凭证与 `CaptchaHelper` 缺少空值防御**
    - **原问题**：`RedisCaptchaStorage#consumeVerification` 未校验空 `uuid`/`verification` 触发底层 500；`CaptchaHelper#check`/`serverSecondCheck` 未判空 `request` 抛 NPE。
    - **修复**：`consumeVerification` 对空白入参返回 `false`，`putVerification` 对空白入参抛 `IllegalArgumentException`；`CaptchaHelper` 入口判空统一抛 `BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING)`。
    - **测试**：`RedisCaptchaStorageTest`、`CaptchaHelperTest`。

- [ ] **[M-18 / 已修复] 内置 `CaptchaHandler` 优先级未让渡自定义扩展**
    - **原问题**：4 个内置 Bean 未标 `@Order`，与 `CaptchaHelper` 的 `putIfAbsent` 组合可能导致未标 `@Order` 的自定义 Handler 被静默忽略。
    - **修复**：`CaptchaAutoConfiguration` 中 4 个内置 `CaptchaHandler` Bean 统一加 `@Order(Ordered.LOWEST_PRECEDENCE)`。
    - **测试**：`CaptchaAutoConfigurationTest`。

- [ ] **[L-7 / 已修复] `cache-type=local` 配置与图形验证码存储割裂**
    - **原问题**：`CaptchaAutoConfiguration#captchaStorage` 无条件装配 `RedisCaptchaStorage`，无 Redis 环境下设为 `local` 仍启动失败。
    - **修复**：为 `RedisCaptchaStorage` 增加 `cache-type=redis (matchIfMissing=true)` 与 `@ConditionalOnBean({StringRedisTemplate.class, RedisTemplateHelper.class})`；新增轻量级带 TTL 清理的 `LocalCaptchaStorage` 按 `cache-type=local` 自动装配。
    - **测试**：`LocalCaptchaStorageTest`、`CaptchaAutoConfigurationTest`。

- [ ] **[L-12 / 已修复] 模块文档漂移**
    - **修复**：修正 `ddf-common-captcha/CLAUDE.md` 中 `CaptchaHandler` 接口示例，与真实签名（`getCaptchaType()`、`generate()`、`void verify(CaptchaCheckRequest)`）对齐。

---

### 2. `ddf-common-alarm`

- [ ] **[H-1 / 按确认方案修复] `BIZ_RESOURCE` 复用 `mappingException` 并支持配置 `mappingCode`**
    - **原问题**：`BIZ_RESOURCE` 场景下空 `routeKey` 被回退为 `applicationName`，导致配置了 `mappingException[applicationName]` 时业务资源告警被异常机器人劫持。
    - **修复**：
        - `DingTalkProperties` / `LarkProperties` 的 `getBizProperties`、`getCodeProperties` 保留复用 `mappingException` 并补 `StringUtils.isNotBlank(mappingCode)` 防御。
        - `DingTalkAlarmChannel#resolveProperties` / `LarkAlarmChannel#resolveProperties` 在 `BIZ_RESOURCE` 场景下直接传递 `routeKey`（不再把空 `routeKey` 回退为 `applicationName`）。
        - `AlarmProperties` 新增 `bizResourceMappingCode`（`customizer.infra.alarm.biz-resource-mapping-code`）。
        - `TableNotifyImpl` 新增重载构造器 `(AlarmDispatcher, Supplier<String>)`（保留原单参构造兼容），3 个 `build*Message` 方法写入 `.routeKey(resolveMappingCode())`，由 `AlarmAutoConfiguration` 注入 `alarmProperties::getBizResourceMappingCode`。
    - **测试**：`DingTalkAlarmChannelTest`、`LarkAlarmChannelTest`、`TableNotifyImplTest`。

- [ ] **[H-2 / 已修复] 异常告警去重键缺少应用隔离且回退 `errorMessage` 拼接完整堆栈**
    - **原问题**：`CodeExceptionNotify` 去重键未含应用名，多服务共用 Redis 互相误抑制；`errorCode` 为空时直接将完整多行堆栈拼作 Redis Key。
    - **修复**：`dedupKey` 改为 `exception:<appKey>:<target>`（应用名为空回退 `unknown`）；回退 `errorMessage` 时取 SHA-256 前 16 位短哈希 `msg:<hash>`。
    - **测试**：`CodeExceptionNotifyTest`。

- [ ] **[M-1 / 已修复] 钉钉每日配额检查未 fail-open 且跨机器人共享配额**
    - **原问题**：Redis 故障时配额查询抛异常直接丢告警，违背 `AlarmDispatcher` fail-open 设计；`quotaKey` 不含机器人维度互相抢占额度。
    - **修复**：`DingTalkAlarmChannel#enforceDailyQuota` 捕获非 `AlarmSendException` 异常记录 warn 后降级放行；`quotaKey` 纳入目标机器人 `accessToken` 的 SHA-256 短哈希隔离配额。
    - **测试**：`DingTalkAlarmChannelTest`。

- [ ] **[M-2 / 已修复] Lark Post 富文本与卡片内容块缺少长度截断保护**
    - **原问题**：大堆栈异常/日志告警易超飞书 20–30KB 上限被拒收。
    - **修复**：`LarkAlarmChannel#buildPostPayload` 增加总字符上限 `MAX_POST_LENGTH = 15000` 截断并追加提示；`buildInteractiveCard` 对 `itemsMd` 与 `lines` 增加单块上限 `MAX_CARD_BLOCK_LENGTH = 8000` 截断。
    - **测试**：`LarkAlarmChannelTest`。

- [ ] **[M-3 / 已修复] `DingTalkTransport` 异常未脱敏 `access_token` / `sign`**
    - **原问题**：异常消息与 cause 链直接透传，日志可能泄露机器人凭据。
    - **修复**：参考 `DefaultLarkTransport` 在 `DingTalkTransport#defaultTransport` 中清理异常消息中的敏感参数，cause 链含敏感信息时剥离原始 cause。
    - **测试**：新建 `DingTalkTransportTest`。

- [ ] **[M-4 / 已修复] 异常监听同步路径缺少空时间戳防御与线程池拒绝隔离**
    - **原问题**：`payload.getTimestamps() == null` 拆箱 NPE；`dispatchAsync` 未隔离 `RejectedExecutionException`；`CallerRunsPolicy` 在队列满时用外部 Webhook IO 阻塞业务/日志线程。
    - **修复**：`CodeExceptionNotify` 对空时间戳回退当前毫秒时间；`AlarmDispatcher#dispatchAsync` 捕获 `RejectedExecutionException` 记录 warn 降级；`AlarmThreadConfig#globalExceptionExecutor` 拒绝策略改为丢弃并打印 warn 日志。
    - **测试**：`CodeExceptionNotifyTest`、`AlarmDispatcherTest`。

- [ ] **[L-1 / 已修复] `AlarmMessage.Section` 空集合 NPE 与两渠道截断边界偏差**
    - **修复**：`AlarmMessage.Section` 构造器将 `null` 归一化为空集合并在两渠道渲染处防御判空；`LarkAlarmChannel` 截断时预留元素位保证 `elements.size() <= MAX_CARD_ELEMENTS`；`DingTalkAlarmChannel` 用 `truncated` 标志确保恰好达到上限跳过剩余区块时稳定输出截断提示。
    - **测试**：`AlarmMessageTest`、`DingTalkAlarmChannelTest`、`LarkAlarmChannelTest`。

---

### 3. `ddf-common-websocket`

- [ ] **[H-3 / 已修复] 缺失 `server.port` 配置导致建连与指令下发 NPE**
    - **原问题**：`EnvironmentHelper#getPort()` 对缺失 `server.port` 强抛 NPE，且 `RemoveOfflineKeyListener` 空端口静默跳过清理，三处端口解析不一致。
    - **修复**：新增 `WsNodeAddressHelper` 统一解析端口（`local.server.port` -> `server.port` -> 默认 `8080`），在 `WsSessionRegistry`、`WsMessageServiceImpl`、`RemoveOfflineKeyListener` 统一复用。
    - **测试**：新建 `WsNodeAddressHelperTest`，更新相关测试。

- [ ] **[H-4 / 已修复] 多事务管理器场景下 `CmdDispatcher` 装配启动失败**
    - **原问题**：`WebSocketConfig#cmdDispatcher` 调用 `transactionManagerProvider.getIfAvailable()`，存在多个非 `@Primary` 事务管理器时抛 `NoUniqueBeanDefinitionException`。
    - **修复**：改为 `getIfUnique()`，存在多候选时记录 warn 日志并降级为不包裹全局事务。
    - **测试**：`WebSocketConfigStructureTest`。

- [ ] **[H-5 / 已修复] 损坏 Redis 记录阻断主体重连自愈并分裂本地状态**
    - **原问题**：`WsSessionRegistry#active` 先写本地 `sessionMap` 后反序列化 Redis 旧值未捕获异常，坏数据阻断重连且无法覆盖自愈。
    - **修复**：`active()` 与 `findRemoteSession()` 均捕获 JSON 反序列化异常并打 warn（分别允许新会话覆盖自愈 / 返回 `null`）。
    - **测试**：`WsSessionRegistryTest`。

- [ ] **[H-6 / 已修复] 群发（`SendMode.ALL`）绕过加密通道且单连接异常中断广播**
    - **原问题**：直接调用 `session.sendMessage(new TextMessage(v))` 绕过 `messageSecret` 加密，且仅捕获 `IOException`，单条连接运行时异常中断剩余本机推送与跨节点转发。
    - **修复**：统一通过 `sessionRegistry.sendMessage(target, msg)` 发送并在单条发送外层捕获 `Exception` 隔离失败。
    - **测试**：`WsMessageServiceImplTest`。

- [ ] **[H-7 / 已修复] `CmdDispatcher` 异常分支先写库再唤醒等待线程导致 DB 故障死等**
    - **原问题**：`catch (Exception e)` 先执行 `@Transactional` 日志落库，DB 故障时跳过 `completeDefaultIfPending` 导致同步调用阻塞至超时；且未区分 `REQUEST`/`RESPONSE` 就回发异常信息。
    - **修复**：异常分支优先调用 `completeDefaultIfPending(...)`，落库与回发分别 `try-catch` 隔离；仅 `Message.Type.REQUEST` 回发通用错误报文（不透传内部异常细节）。
    - **测试**：`CmdDispatcherTest`。

- [ ] **[M-5 / 已修复] 无分布式锁模式下离线清理存在 HGET/HDEL 跨节点竞态**
    - **修复**：`WsSessionRegistry#doModifyStatus` 改用 Redis Lua 原子条件删除脚本 `CONDITIONAL_OFFLINE_HDEL_SCRIPT`（同时校验 `serverAddress` 与 `statusChangeTime <= sessionOnlineTime`）。
    - **测试**：`WsSessionRegistryTest`。

- [ ] **[M-6 / 已修复] ZK 分布式锁抢锁失败静默跳过上下线且锁键未对齐三元组**
    - **修复**：`active()` 校验 `authPrincipal` 非空；`executeWithLock()` 基于 `(loginType, accessKeyId, authCode)` 清洗 `/` 后构建锁路径，并为 `lockWork` 传入显式 `failureHandler`（打 error 并抛 `IllegalStateException`）。
    - **测试**：`WsSessionRegistryTest`。

- [ ] **[M-7 / 已修复] `RSAEncryptProcessor` Bean 重命名未保留旧别名**
    - **修复**：`WebSocketConfig` 改为 `@Bean({"RSAEncryptProcessor", "rsaEncryptProcessor"})` 兼顾默认配置与存量配置平滑升级。
    - **测试**：`WebSocketConfigStructureTest`。

- [ ] **[M-8 / 已修复] 非法消息兜底关闭绕过装饰器锁**
    - **修复**：`HandlerMessageServiceImpl` 移除 `getDelegate().close()`，统一调用 `webSocketSessionWrapper.getWebSocketSession().close()`。
    - **测试**：`DefaultWebSocketHandlerAndHandlerMessageServiceTest`。

- [ ] **[M-9 / 文档明确] 入站 HMAC 验签协议边界说明**
    - **修复**：保持现有客户端协议兼容，在 `RSAEncryptProcessor#decryptMessage` Javadoc 与 `ddf-common-websocket/CLAUDE.md` 中明确注明以明文 `cmd` 作 HMAC 密钥仅覆盖 `body` 属于历史协议完整性校验而非抗伪造认证。

- [ ] **[L-2 / 已修复] 自定义握手拦截器缺失 `SERVER_IP` 拼出 `"null:<port>"`**
    - **修复**：`WsSessionRegistry#active` 读取不到 `SERVER_IP` 时回退 `NetUtils.getLocalHostAddress()`。
    - **测试**：`WsSessionRegistryTest`。

---

### 4. `ddf-common-mvc` / `ddf-common-log4j` / `ddf-common-stomp`

- [ ] **[H-8 & L-3 / 已修复] `RequestSignAspect` 缺少 `@Order` 及 `BaseSign` 强依赖参数名**
    - **原问题**：缺少 `@Order` 与 `@Cacheable`/`@Transactional` 同级可能导致缓存绕过验签；提取 `BaseSign` 前强制检查接口 `parameterNames`；全不可序列化参数静默跳过无提示。
    - **修复**：类上增加 `@Order(Ordered.HIGHEST_PRECEDENCE + 10)`；优先直接从 `joinPoint.getArgs()` 查找 `BaseSign` 验签，仅普通参数路径强依赖 `parameterNames`；全不可序列化参数导致 `paramMap` 为空时打印 warn 日志。
    - **测试**：`RequestSignAspectTest`。

- [ ] **[M-10 / 已修复] `GlobalExceptionProcessor` 默认 Locale 误变为 `Locale.CHINA`**
    - **修复**：恢复为 `Locale.ENGLISH`，与重构前、`I18nMessageResolver` 及 `MessageSourceUtil` 保持一致。
    - **测试**：`GlobalExceptionProcessorTest` 补充缺 `language` 请求头用例。

- [ ] **[M-11 / 已修复] `AbstractExceptionHandler` 延迟至运行期 NPE**
    - **修复**：`CommonExceptionAdvice` 新增接收 `GlobalExceptionProcessor` 的构造器并在 `MvcAutoConfiguration` 显式注入；`AbstractExceptionHandler#setGlobalExceptionProcessor` 改为 `protected` 并去掉 `required = false`。
    - **测试**：`AbstractExceptionHandlerResolveTest`、`MvcAutoConfigurationTest`。

- [ ] **[M-12 & M-13 & L-4 / 已修复] `ErrorInterceptorAppender` 异常隔离、生命周期安全与重复告警抑制**
    - **修复**：`ignoreExceptions` 改为 `true`，支持可选 `@PluginElement("Filter")` 与 `name` 判空；`append()` 外层 `catch (Throwable)`；发布前校验 `ConfigurableApplicationContext#isActive()`；首次解析到非空应用名后 `volatile` 缓存；抑制 `ALARM_FILE` logger 及 `"全局异常捕获到告警异常"` 消息，消除 `AlarmException` 双份告警。
    - **测试**：`ErrorInterceptorAppenderTest`。

- [ ] **[M-14 / 已修复] `StompMessageHelper` 广播去重 IP 碰撞与 NPE**
    - **修复**：构造时生成实例唯一标识 `NetUtils.getLocalHostAddress() + ":" + UUID.randomUUID()` 作为 `delegateHost`，接收判等改用 `!Objects.equals(host, this.instanceId)`。
    - **测试**：新建 `StompMessageHelperTest`。

---

### 5. `ddf-common-api` / `ddf-common-core` / `ddf-common-redis` / `ddf-common-authentication`

- [ ] **[M-20 / 已修复] `NetUtils` 永久缓存 `"unknown"` 无法自愈且静默吞掉 `Throwable`**
    - **修复**：移除静态 `Holder`，改为 `volatile String cachedHost` 仅固化非空且非 `"unknown"` 的有效地址，失败允许后续重试自愈；收窄为 `catch (Exception)` 并打 warn 日志。
    - **测试**：`NetUtilsTest`。

- [ ] **[H-10 / 已修复] `IdsUtil` 启动早期异常永久毒化 `FALLBACK` 缓存**
    - **修复**：仅在成功解析到真实 `LocalIdGenerator` Bean 时才写入 `cached`；捕获异常记录 warn 后临时返回 `FALLBACK`；`context == null` 时清空 `cached` 释放容器强引用。
    - **测试**：`IdsUtilTest`。

- [ ] **[M-16 / 已修复] `GlobalCrypto` 强制公私钥同时配置阻断单侧最小权限部署**
    - **修复**：拆分为独立的 `cachedPublicRsa` 与 `cachedPrivateRsa` 缓存槽，按操作所需单侧密钥独立校验与构建，保留 `@RefreshScope` 动态重建。
    - **测试**：`GlobalCryptoTest`。

- [ ] **[L-5 & L-6 / 已修复] `RequestSignatureVerifier` 溢出边界、嵌套平铺测试与 Core 自动配置冒烟测试**
    - **修复**：`verifyTimestamp` 改用 `Duration.between(...).abs().compareTo(maxSkew) > 0`；`RequestSignatureVerifierTest` 补充嵌套 `Map`/`List` 平铺验签测试；新增 `CoreAutoConfigurationTest`（注册 `RefreshScope`）验证核心 Bean 自动装配与 `@ConditionalOnMissingBean` 退让。

- [ ] **[H-13 / 已修复] 滑动窗口限流底层 Lua 未续期 TTL 导致临界双倍穿透**
    - **修复**：`ddf-common-redis/src/main/resources/lua/sliderWindowCount.lua` 去掉 `if (currentCount == 0)` 条件，每次 `ZADD` 后无条件执行 `PEXPIRE` 实现真正滑动续期。

- [ ] **[H-9 & M-15 / 已修复] `leakyBucketRateLimitAcquire` 过期竞态、忽略 `permits`、缺 `key` 校验与溢出边界**
    - **修复**：校验 `key` 非空白与 `0 < permits <= rate`；安全防溢出计算 `keepAliveTime`；切换至 Redisson 3.52.0 原生 4 参 `trySetRate`/`setRate` 移除尾部冗余 `expire`；调用 `tryAcquire(permits)` 并对 `"RateLimiter is not initialized"` 的 `RedisException` 做一次重建重试。
    - **测试**：`RedisTemplateHelperTest`、同步更新 `RateLimitAlgorithmTest`。

- [ ] **[M-19 & L-8 / 已修复] `AuthenticateTokenFilter` 兼容构造器与空配置拆箱 NPE**
    - **修复**：保留 5 参兼容构造器；7 参构造器对 `applicationEventPublisher`/`signatureVerifier`/`localIdGenerator` 支持 `@Nullable` 兜底默认实例；`timeForceCheckDiffMinute` 为 `null` 时回退默认值 `10`。
    - **测试**：`AuthenticateTokenFilterTest`、`AuthenticationAutoConfigurationTest`。

---

### 6. `ddf-common-limit` / `ddf-common-ids-service` / `ddf-common-script`

- [ ] **[M-21-1 & L-9 / 已修复] `RateLimitExecutor` 同算法多窗口 Key 碰撞、空 key NPE 与 `windowSeconds <= 0` 静默兜底**
    - **修复**：对空白 `rawKey` 和 `windowSeconds <= 0` 统一抛 `IllegalArgumentException` 快速失败；`resolveAlgorithmKey` 将非 `tokenBucket` 算法的窗口/速率维度纳入隔离键（`slidingWindow` -> `:slidingWindow:<windowSeconds>s`，`leakyBucket` -> `:leakyBucket:<rate>_<windowSeconds>s`，其他非 `tokenBucket` -> `:<algorithm>:<windowSeconds>s`）。
    - **测试**：`RateLimitExecutorTest`。

- [ ] **[M-21-2 / 已修复] `IdGenRegistry` 无匹配策略强行回退首位**
    - **修复**：`get`/`list` 在无 `IDGen` 返回 `supports(key) == true` 时改为抛出 `BusinessException(IdsErrorCodeEnum.KEY_NOT_EXISTS)`；同步更新 `ddf-common-ids-service/CLAUDE.md` 自定义 `IDGen` 示例覆写 `supports(String key)`。
    - **测试**：`IdGenRegistryTest`。

- [ ] **[M-21-3 / 已修复] `IdsServiceAutoConfiguration` 缺少 `@ConditionalOnMissingBean` 及多 `SnowflakeIDGenImpl` 启动冲突**
    - **修复**：为 `segmentIDGen`、`snowflakeIDGen`、`idGenRegistry`、`idsApi` 补全 `@ConditionalOnMissingBean`；`idsApi` 改用 `snowflakeIDGenProvider.getIfUnique()` 并带多候选告警回退。
    - **测试**：新建 `IdsServiceAutoConfigurationTest`。

- [ ] **[M-21-4 / 已修复] `ZkWorkerIdAssigner` 资源泄漏与 `SegmentIDGenImpl` 生命周期边界**
    - **修复**：`SnowflakeZookeeperHolder` 新增幂等 `destroy()` 关闭 Curator 与定时线程池；`ZkWorkerIdAssigner` 实现 `DisposableBean` 托管销毁；`SegmentIDGenImpl#init(boolean)` 增加 `synchronized` 幂等保护，`destroy()` 开头立即置 `initOK = false`。
    - **测试**：新建 `ZkWorkerIdAssignerTest`，更新 `SegmentIDGenImplTest`。

- [ ] **[L-10 / 已修复] `SnowflakeIDGenImpl` / `IdsApiImpl` 空参数校验不一致**
    - **修复**：`SnowflakeIDGenImpl` 构造器校验 `beginTimestamp` 非空；`IdsApiImpl#getMultiId`/`getMultiIds` 补齐空 `key` 校验抛 `NoKeyException`。
    - **测试**：`SnowflakeIDGenImplTest`、`IdsApiImplTest`。

- [ ] **[H-14 & M-21-5 & L-11 / 已修复] iOS 迁移工具并发状态机、保留修改时间、删除前大小校验与 FX 进度节流**
    - **修复**：
        - `IosMigrationService`：禁止 `targetRoot == sourceDir`（归一化比较）；`Files.copy` 改用 `StandardCopyOption.COPY_ATTRIBUTES`（移除 `REPLACE_EXISTING`）并显式补写修改时间；`deleteSources` 前置校验增加 `Files.size(target) == entry.size()`，不一致则整体中止删除。
        - `IosMigrationPanel`：统一忙碌状态机禁用所有操作/筛选控件；`startDelete()` 改用模态 `showAndWait()`；FX 线程拷贝快照传后台删除线程并兜底恢复 UI，删后清理已完成项并复位回【预览】态；进度回调按 `>= 50ms` 或 `1.0` 节流，并在进度与异常回调校验 `generation == planGeneration`。
    - **测试**：`IosMigrationServiceTest`。

---

### 7. 文档清理与跳过项

- [ ] **[L-12 / 已修复] 全库过时文档清理**
    - 已更新：`ddf-common-captcha/CLAUDE.md`、`ddf-common-limit/CLAUDE.md`、`ddf-common-mvc/CLAUDE.md`、`ddf-common-ids-service/CLAUDE.md`、`ddf-common-websocket/CLAUDE.md`、`ddf-common-core/README.md`、`ddf-common-core/README.zh-CN.md`、`ddf-common-mvc/README.md`、`ddf-common-mvc/README.zh-CN.md`、`docs/integration/ddf-common-core.md`、`docs/integration/ddf-common-mvc.md`、`docs/updates/master-features.md`。
- [ ] **[H-11 & H-12 / 已跳过] `ddf-common-third-party`**
    - 按决策未做任何修改，留待后续直接删除该模块。

---

## 三、本次修复涉及的文件清单

### 生产代码与脚本

- `ddf-common-api/src/main/java/com/ddf/boot/common/api/util/NetUtils.java`
- `ddf-common-core/src/main/java/com/ddf/boot/common/core/util/IdsUtil.java`
- `ddf-common-core/src/main/java/com/ddf/boot/common/core/crypto/GlobalCrypto.java`
- `ddf-common-core/src/main/java/com/ddf/boot/common/core/crypto/RequestSignatureVerifier.java`
- `ddf-common-redis/src/main/resources/lua/sliderWindowCount.lua`
- `ddf-common-redis/src/main/java/com/ddf/boot/common/redis/helper/RedisTemplateHelper.java`
- `ddf-common-authentication/src/main/java/com/ddf/boot/common/authentication/filter/AuthenticateTokenFilter.java`
- `ddf-common-captcha/src/main/java/com/ddf/common/captcha/config/AjCaptchaAutoConfiguration.java`
- `ddf-common-captcha/src/main/java/com/ddf/common/captcha/config/AjCaptchaServiceAutoConfiguration.java`
- `ddf-common-captcha/src/main/java/com/ddf/common/captcha/config/AjCaptchaStorageAutoConfiguration.java`
- `ddf-common-captcha/src/main/java/com/ddf/common/captcha/config/CaptchaAutoConfiguration.java`
- `ddf-common-captcha/src/main/java/com/ddf/common/captcha/helper/CaptchaHelper.java`
- `ddf-common-captcha/src/main/java/com/ddf/common/captcha/storage/LocalCaptchaStorage.java` *(新增)*
- `ddf-common-captcha/src/main/java/com/ddf/common/captcha/storage/RedisCaptchaStorage.java`
- `ddf-common-limit/src/main/java/com/ddf/boot/common/limit/ratelimit/handler/RateLimitExecutor.java`
- `ddf-common-ids-service/src/main/java/com/ddf/common/ids/service/api/impl/IdsApiImpl.java`
- `ddf-common-ids-service/src/main/java/com/ddf/common/ids/service/config/IdsServiceAutoConfiguration.java`
- `ddf-common-ids-service/src/main/java/com/ddf/common/ids/service/service/IdGenRegistry.java`
- `ddf-common-ids-service/src/main/java/com/ddf/common/ids/service/service/impl/segment/SegmentIDGenImpl.java`
- `ddf-common-ids-service/src/main/java/com/ddf/common/ids/service/service/impl/snowflake/SnowflakeIDGenImpl.java`
- `ddf-common-ids-service/src/main/java/com/ddf/common/ids/service/service/impl/snowflake/SnowflakeZookeeperHolder.java`
- `ddf-common-ids-service/src/main/java/com/ddf/common/ids/service/service/impl/snowflake/ZkWorkerIdAssigner.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/config/DingTalkProperties.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/config/LarkProperties.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/config/AlarmProperties.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/config/AlarmAutoConfiguration.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/config/AlarmThreadConfig.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/notify/TableNotifyImpl.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/notify/CodeExceptionNotify.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/dispatcher/AlarmDispatcher.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/model/AlarmMessage.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/channel/DingTalkAlarmChannel.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/channel/LarkAlarmChannel.java`
- `ddf-common-alarm/src/main/java/com/ddf/boot/common/alarm/transport/DingTalkTransport.java`
- `ddf-common-log4j/src/main/java/com/ddf/boot/common/log4j/appender/ErrorInterceptorAppender.java`
- `ddf-common-mvc/src/main/java/com/ddf/boot/common/mvc/requestsign/RequestSignAspect.java`
- `ddf-common-mvc/src/main/java/com/ddf/boot/common/mvc/exception200/GlobalExceptionProcessor.java`
- `ddf-common-mvc/src/main/java/com/ddf/boot/common/mvc/exception200/AbstractExceptionHandler.java`
- `ddf-common-mvc/src/main/java/com/ddf/boot/common/mvc/exception200/CommonExceptionAdvice.java`
- `ddf-common-mvc/src/main/java/com/ddf/boot/common/mvc/config/MvcAutoConfiguration.java`
- `ddf-common-stomp/src/main/java/com/ddf/boot/common/stomp/helpere/StompMessageHelper.java`
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/helper/WsNodeAddressHelper.java` *(新增)*
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/config/WebSocketConfig.java`
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/helper/WsSessionRegistry.java`
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/service/impl/WsMessageServiceImpl.java`
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/listeners/RemoveOfflineKeyListener.java`
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/helper/CmdDispatcher.java`
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/handler/impl/HandlerMessageServiceImpl.java`
- `ddf-common-websocket/src/main/java/com/ddf/boot/common/websocket/interceptor/RSAEncryptProcessor.java`
- `ddf-common-script/src/main/java/com/ddf/boot/common/script/file/dedup/IosMigrationService.java`
- `ddf-common-script/src/main/java/com/ddf/boot/common/script/file/dedup/ui/IosMigrationPanel.java`

### 单元测试（新增 / 更新）

- `ddf-common-api/src/test/java/com/ddf/boot/common/api/util/NetUtilsTest.java`
- `ddf-common-core/src/test/java/com/ddf/boot/common/core/util/IdsUtilTest.java`
- `ddf-common-core/src/test/java/com/ddf/boot/common/core/crypto/GlobalCryptoTest.java`
- `ddf-common-core/src/test/java/com/ddf/boot/common/core/crypto/RequestSignatureVerifierTest.java`
- `ddf-common-core/src/test/java/com/ddf/boot/common/core/config/CoreAutoConfigurationTest.java` *(新增)*
- `ddf-common-redis/src/test/java/com/ddf/boot/common/redis/helper/RedisTemplateHelperTest.java`
- `ddf-common-authentication/src/test/java/com/ddf/boot/common/authentication/filter/AuthenticateTokenFilterTest.java`
- `ddf-common-authentication/src/test/java/com/ddf/boot/common/authentication/config/AuthenticationAutoConfigurationTest.java`
- `ddf-common-captcha/src/test/java/com/ddf/common/captcha/config/CaptchaAutoConfigurationTest.java`
- `ddf-common-captcha/src/test/java/com/ddf/common/captcha/helper/CaptchaHelperTest.java`
- `ddf-common-captcha/src/test/java/com/ddf/common/captcha/storage/LocalCaptchaStorageTest.java` *(新增)*
- `ddf-common-captcha/src/test/java/com/ddf/common/captcha/storage/RedisCaptchaStorageTest.java`
- `ddf-common-limit/src/test/java/com/ddf/boot/common/limit/ratelimit/algorithm/RateLimitAlgorithmTest.java`
- `ddf-common-limit/src/test/java/com/ddf/boot/common/limit/ratelimit/handler/RateLimitExecutorTest.java`
- `ddf-common-ids-service/src/test/java/com/ddf/common/ids/service/api/impl/IdsApiImplTest.java`
- `ddf-common-ids-service/src/test/java/com/ddf/common/ids/service/config/IdsServiceAutoConfigurationTest.java` *(新增)*
- `ddf-common-ids-service/src/test/java/com/ddf/common/ids/service/service/IdGenRegistryTest.java`
- `ddf-common-ids-service/src/test/java/com/ddf/common/ids/service/service/impl/segment/SegmentIDGenImplTest.java`
- `ddf-common-ids-service/src/test/java/com/ddf/common/ids/service/service/impl/snowflake/SnowflakeIDGenImplTest.java`
- `ddf-common-ids-service/src/test/java/com/ddf/common/ids/service/service/impl/snowflake/ZkWorkerIdAssignerTest.java` *(新增)*
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/channel/DingTalkAlarmChannelTest.java`
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/channel/LarkAlarmChannelTest.java`
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/notify/TableNotifyImplTest.java`
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/notify/CodeExceptionNotifyTest.java`
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/dispatcher/AlarmDispatcherTest.java`
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/model/AlarmMessageTest.java`
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/config/AlarmAutoConfigurationStructureTest.java`
- `ddf-common-alarm/src/test/java/com/ddf/boot/common/alarm/transport/DingTalkTransportTest.java` *(新增)*
- `ddf-common-log4j/src/test/java/com/ddf/boot/common/log4j/appender/ErrorInterceptorAppenderTest.java`
- `ddf-common-mvc/src/test/java/com/ddf/boot/common/mvc/requestsign/RequestSignAspectTest.java`
- `ddf-common-mvc/src/test/java/com/ddf/boot/common/mvc/exception200/GlobalExceptionProcessorTest.java`
- `ddf-common-mvc/src/test/java/com/ddf/boot/common/mvc/exception200/AbstractExceptionHandlerResolveTest.java`
- `ddf-common-mvc/src/test/java/com/ddf/boot/common/mvc/config/MvcAutoConfigurationTest.java`
- `ddf-common-stomp/src/test/java/com/ddf/boot/common/stomp/helpere/StompMessageHelperTest.java` *(新增)*
- `ddf-common-websocket/src/test/java/com/ddf/boot/common/websocket/helper/WsNodeAddressHelperTest.java` *(新增)*
- `ddf-common-websocket/src/test/java/com/ddf/boot/common/websocket/config/WebSocketConfigStructureTest.java`
- `ddf-common-websocket/src/test/java/com/ddf/boot/common/websocket/helper/WsSessionRegistryTest.java`
- `ddf-common-websocket/src/test/java/com/ddf/boot/common/websocket/service/impl/WsMessageServiceImplTest.java`
- `ddf-common-websocket/src/test/java/com/ddf/boot/common/websocket/helper/CmdDispatcherTest.java`
- `ddf-common-websocket/src/test/java/com/ddf/boot/common/websocket/handler/DefaultWebSocketHandlerAndHandlerMessageServiceTest.java`
- `ddf-common-script/src/test/java/com/ddf/boot/common/script/file/dedup/IosMigrationServiceTest.java`

---

## 四、提交前待办提醒

1. **删除 `ddf-common-third-party`**：按计划移除该模块及相关父 POM 引用（其 H-11/H-12 本次已跳过）。
2. **避免提交构建产物**：未跟踪目录 `out/` 不要纳入暂存，建议补充至 `.gitignore`。
3. **WSL Maven 仓库路径**：本机 `settings.xml` 配置的 `<localRepository>D:\maven_repository</localRepository>` 在 WSL 下会落到当前目录，WSL 内运行 Maven 请继续携带 `-Dmaven.repo.local=/mnt/d/maven_repository` 或配置独立 Linux `settings.xml`。
4. **父 POM 测试失败忽略（已处理）**：已移除根 `pom.xml` 中 `maven-surefire-plugin` 的 `<testFailureIgnore>true</testFailureIgnore>`，测试失败将直接阻断构建。
