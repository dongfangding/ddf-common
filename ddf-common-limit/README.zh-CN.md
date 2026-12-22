# ddf-common-limit

> 接口限流与防重复提交模块。提供基于 Redis 的分布式多算法限流（**令牌桶 `tokenBucket` / 滑动窗口 `slidingWindow` / 漏桶 `leakyBucket`**，支持 `@RateLimit`、`@MultiRateLimit`、受限 SpEL 条件与自定义算法扩展）以及表单/接口防重（`@Repeatable`）。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-limit` 解决的是 **「接口流量治理与并发幂等保护」** 问题。

| 场景      | 典型问题               | 模块提供的能力                                                                 |
|---------|--------------------|-------------------------------------------------------------------------|
| 接口流量保护  | 突发流量打垮下游服务或数据库     | `@RateLimit` 支持令牌桶 / 滑动窗口 / 漏桶三种内置分布式算法                                 |
| 多维组合限流  | 既要控全局 QPS，又要按用户/IP 限频 | `@MultiRateLimit` 组合多条规则，自动隔离不同算法/窗口的 Redis Key 命名空间                  |
| 热点参数条件限流 | 仅针对特定参数或用户组生效      | `@RateLimit(condition = "#req.vip == false")` 受限只读 SpEL 条件求值          |
| 防重复提交   | 用户连续点击造成重复下单 / 扣款  | `@Repeatable` 基于请求指纹（Redis 分布式锁/占位）在时间窗口内拦截重复请求                        |
| 限流告警联动  | 触发限流时需要上报监控或推送告警   | 发布 `RateLimitTriggeredEvent` 事件（携带 `key` 与 `algorithm`）                  |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-limit</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> 本模块已包含在 `ddf-common-starter-web` 与 `ddf-common-starter-default` 中，且传递引入 `ddf-common-redis`。
> `LimitAutoConfiguration` 会在 `RedisCustomizeAutoConfiguration` 之后且容器中存在 `RedisTemplateHelper` 时自动注册三种内置 `RateLimitAlgorithm` Bean。

---

## 3. 最小化配置

在启动类或配置类上分别启用限流与防重：

```java
@SpringBootApplication
@EnableRateLimit(
    globalKeyGenerator = GlobalRateLimitKeyGenerator.BEAN_NAME, // 默认全局维度
    max = 100,                                                  // 默认桶容量 / 窗口上限
    rate = 20                                                   // 默认每秒令牌恢复 / 放行速率
)
@EnableRepeatable(
    interval = 3000                                             // 默认防重窗口 3000 毫秒
)
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
```

> 使用 `@RateLimit(condition = "...")` 时，请确保编译期已开启 `javac -parameters`（Spring Boot Maven Parent 默认已开启），以便解析方法参数名。

---

## 4. 核心 API 使用指南

### 4.1 三种内置限流算法

| 算法标识（`algorithm`） | 实现类                              | 消费参数                      | 底层实现                          |
|-------------------|----------------------------------|---------------------------|-------------------------------|
| `tokenBucket`（默认） | `TokenBucketRateLimitAlgorithm`  | `max`、`rate`              | Redis Lua Hash 令牌桶脚本          |
| `slidingWindow`   | `SlidingWindowRateLimitAlgorithm`| `max`、`windowSeconds`     | Redis Lua ZSet 滑动窗口脚本         |
| `leakyBucket`     | `LeakyBucketRateLimitAlgorithm`  | `rate`、`windowSeconds`    | Redisson `RRateLimiter`       |

```java
@RestController
@RequestMapping("/api")
public class OrderController {

    // 1. 令牌桶（默认）：最大突发 100，每秒恢复 20 个令牌
    @RateLimit(max = 100, rate = 20)
    @GetMapping("/orders")
    public ResponseData<List<OrderVO>> listOrders() {
        return ResponseData.success(orderService.list());
    }

    // 2. 滑动窗口：每个用户每 60 秒最多 5 次
    @RateLimit(
        algorithm = SlidingWindowRateLimitAlgorithm.ALGORITHM,
        keyGenerator = IdentityRateLimitKeyGenerator.BEAN_NAME,
        max = 5,
        windowSeconds = 60
    )
    @PostMapping("/sms/send")
    public ResponseData<Void> sendSms(@RequestBody SmsRequest req) {
        smsService.send(req);
        return ResponseData.success();
    }

    // 3. 漏桶：按客户端 IP 每 10 秒均匀放行 3 次
    @RateLimit(
        algorithm = LeakyBucketRateLimitAlgorithm.ALGORITHM,
        keyGenerator = IpRateLimitKeyGenerator.BEAN_NAME,
        rate = 3,
        windowSeconds = 10
    )
    @PostMapping("/export")
    public ResponseData<Void> exportData() {
        return ResponseData.success();
    }
}
```

### 4.2 多规则组合限流（`@MultiRateLimit`）与豁免（`@RateLimitIgnore`）

```java
@MultiRateLimit(rules = {
    // 规则 1：接口全局每秒令牌桶保护
    @RateLimit(keyGenerator = GlobalRateLimitKeyGenerator.BEAN_NAME, max = 500, rate = 100),
    // 规则 2：单用户 60 秒滑动窗口最多 10 次
    @RateLimit(algorithm = "slidingWindow", keyGenerator = IdentityRateLimitKeyGenerator.BEAN_NAME,
               max = 10, windowSeconds = 60),
    // 规则 3：单 IP 10 秒漏桶最多放行 20 次
    @RateLimit(algorithm = "leakyBucket", keyGenerator = IpRateLimitKeyGenerator.BEAN_NAME,
               rate = 20, windowSeconds = 10)
})
@PostMapping("/seckill")
public ResponseData<Void> seckill(@RequestBody SeckillRequest req) {
    seckillService.execute(req);
    return ResponseData.success();
}
```

> 当类上标注了 `@RateLimit` 时，可在个别无需限流的方法上标注 `@RateLimitIgnore` 豁免。
> 在 `@MultiRateLimit` 中，某条规则不启用限流或 SpEL `condition` 为 `false` 时，仅跳过该条规则（`continue`），其余规则仍会顺序校验；不同非令牌桶算法及不同窗口/速率维度会自动追加 Key 后缀（`:<algorithm>:<dim>`）防止 Redis Key 冲突或 `WRONGTYPE`。

### 4.3 条件限流（受限只读 SpEL）

```java
// 仅对非 VIP 用户启用限流
@RateLimit(max = 10, rate = 2, condition = "#request.vip == false")
@PostMapping("/query")
public ResponseData<String> query(@RequestBody QueryRequest request) {
    return ResponseData.success("ok");
}
```

> 安全说明：条件求值采用 `SimpleEvaluationContext.forReadOnlyDataBinding()`，仅允许只读属性/集合/Map 访问，禁止任意方法调用、构造器及 `T(...)` 类型表达式。

### 4.4 防重复提交（`@Repeatable`）

```java
@Repeatable(interval = 5000, throwError = true)
@PostMapping("/orders")
public ResponseData<OrderVO> createOrder(@RequestBody CreateOrderRequest req) {
    return ResponseData.success(orderService.create(req));
}
```

- `interval`：重复提交判定时间窗（毫秒），默认取 `@EnableRepeatable(interval = ...)`
- `throwError`：触发防重时是否抛出业务异常（默认 `true`）；设为 `false` 时静默拦截

### 4.5 内置 Key 生成器

| Bean 名称（常量）                               | 说明                       |
|-------------------------------------------|--------------------------|
| `globalRateLimitKeyGenerator`             | 按应用名 + 类名 + 方法名全局限流（默认）  |
| `identityRateLimitKeyGenerator`           | 按当前登录 `userId` / `imei` 限流 |
| `ipRateLimitKeyGenerator`                 | 按客户端 IP（`WebUtil.getHost()`）限流 |

---

## 5. 进阶用法 / 扩展点

### 5.1 自定义限流 Key 生成器（`RateLimitKeyGenerator`）

例如按请求参数中的租户 ID 限流：

```java
@Component("tenantRateLimitKeyGenerator")
public class TenantRateLimitKeyGenerator implements RateLimitKeyGenerator {

    @Override
    public String generateKey(JoinPoint joinPoint, RateLimit annotation, RateLimitProperties properties) {
        String tenantId = TenantContext.getCurrentTenantId();
        return ApplicationNamedKeyGenerator.genKey(
            getPrefix(),
            tenantId,
            AopUtil.getJoinPointClass(joinPoint).getName(),
            AopUtil.getJoinPointMethod(joinPoint).getName()
        );
    }
}
```

在注解中指定 `keyGenerator = "tenantRateLimitKeyGenerator"` 即可生效。

### 5.2 自定义限流算法（`RateLimitAlgorithm`）

实现 `RateLimitAlgorithm` 并以算法名称注册为 Spring Bean，即可通过 `@RateLimit(algorithm = "myAlgo")` 调用：

```java
@Component("fixedWindow")
public class FixedWindowRateLimitAlgorithm implements RateLimitAlgorithm {

    @Override
    public String getAlgorithm() {
        return "fixedWindow";
    }

    @Override
    public boolean isNotControlled(int max, int rate) {
        return max <= RateLimitProperties.NOT_CONTROL;
    }

    @Override
    public boolean tryAcquire(RateLimitContext context) {
        // 自定义限流判定逻辑
        return true;
    }
}
```

### 5.3 动态配置刷新（`cloudRefresh = true`）

当开启 `@EnableRateLimit(cloudRefresh = true)` 时，实现 `RateLimitPropertiesCollect` Bean 返回实时配置；`RateLimitExecutor` 每次请求会构建不可变 `RateLimitProperties` 快照并校验合法性，避免并发读写竞争。

### 5.4 监听限流触发事件（`RateLimitTriggeredEvent`）

触发限流时，`RateLimitExecutor` 会先发布 `RateLimitTriggeredEvent` 再抛出 `BusinessException(LimitExceptionCode.RATE_LIMIT)`：

```java
@Component
public class RateLimitAlertListener {

    @EventListener
    public void onRateLimitTriggered(RateLimitTriggeredEvent event) {
        log.warn("触发限流: algorithm={}, key={}", event.getAlgorithm(), event.getKey());
    }
}
```

---

## 6. 与其他模块协作

| 模块                                  | 协作方式                                                                             |
|-------------------------------------|----------------------------------------------------------------------------------|
| `ddf-common-redis`                  | 提供 `RedisTemplateHelper`（令牌桶 Lua、滑动窗口 Lua、Redisson 漏桶）与 `ApplicationNamedKeyGenerator` |
| `ddf-common-mvc`                    | 提供 `AopUtil` 与 `WebUtil`（解析切点注解与客户端 IP）                                         |
| `ddf-common-api`                    | 提供 `UserContextUtil`（身份限流读取用户/设备标识）与 `BusinessException`                            |
| `ddf-common-starter-web` / `default` | 已聚合本模块，添加 `@EnableRateLimit` / `@EnableRepeatable` 即可使用                           |

---

## 7. FAQ

**Q1：限流切面的执行顺序如何？**  
`RateLimitAspect` 声明了 `@Order(Ordered.HIGHEST_PRECEDENCE + 20)`，优先于事务切面（`@Transactional`）执行，避免超限请求无效开启数据库连接或事务。

**Q2：为什么只配了 `max` 没配 `rate`，使用 `slidingWindow` 仍然生效？**  
不同算法按实际消费的参数覆写了 `RateLimitAlgorithm#isNotControlled(max, rate)`：`slidingWindow` 仅检查 `max > 0`，`leakyBucket` 仅检查 `rate > 0`，`tokenBucket` 要求 `max > 0 && rate > 0`。

**Q3：限流逻辑可以脱离 Spring AOP 单独做单元测试吗？**  
可以。核心编排逻辑已收敛在深模块 `RateLimitExecutor` 中，单测可直接 `new RateLimitExecutor(...)` 注入内存版 `RateLimitAlgorithm` 与 `RateLimitKeyGenerator` 验证。

---

## 8. 参考

- 源码：`LimitAutoConfiguration.java`、`ratelimit/handler/RateLimitAspect.java`、`ratelimit/handler/RateLimitExecutor.java`
- 源码：`ratelimit/algorithm/RateLimitAlgorithm.java`、`TokenBucketRateLimitAlgorithm.java`、`SlidingWindowRateLimitAlgorithm.java`、`LeakyBucketRateLimitAlgorithm.java`
- 源码：`ratelimit/keygenerator/RateLimitKeyGenerator.java`、`ratelimit/event/RateLimitTriggeredEvent.java`、`repeatable/annotation/Repeatable.java`
