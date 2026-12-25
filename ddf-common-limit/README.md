# ddf-common-limit

> API rate-limiting and anti-duplicate-submission module. Provides Redis-backed distributed rate limiting
> with three built-in algorithms (**Token Bucket `tokenBucket` / Sliding Window `slidingWindow` / Leaky Bucket `leakyBucket`**),
> `@RateLimit` / `@MultiRateLimit`, read-only SpEL conditions, pluggable `RateLimitAlgorithm` & `RateLimitKeyGenerator` SPIs,
> and `@Repeatable` anti-replay protection.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-limit` solves **"API traffic throttling and duplicate-submission protection"**.

| Scenario                       | Typical Problem                                           | What This Module Provides                                                             |
|--------------------------------|-----------------------------------------------------------|---------------------------------------------------------------------------------------|
| Endpoint traffic protection    | Traffic bursts overwhelm downstream services or databases | `@RateLimit` supporting token-bucket, sliding-window, and leaky-bucket algorithms     |
| Multi-dimensional throttling   | Need both global QPS limits and per-user/IP quotas        | `@MultiRateLimit` evaluates rules sequentially with isolated per-algorithm Redis keys |
| Conditional parameter limits   | Limit only non-VIP callers or specific request parameters | `@RateLimit(condition = "#req.vip == false")` using sandboxed read-only SpEL          |
| Duplicate submission defense   | Rapid double-clicks cause duplicate orders or charges     | `@Repeatable` blocks duplicate requests within a configurable millisecond window      |
| Observability & alerting hooks | Need metrics or alerts when throttling triggers           | Publishes `RateLimitTriggeredEvent` carrying `key` and `algorithm`                    |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-limit</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> Bundled in both `ddf-common-starter-web` and `ddf-common-starter-default`, transitively bringing `ddf-common-redis`.
> `LimitAutoConfiguration` runs after `RedisCustomizeAutoConfiguration` and auto-registers all three built-in `RateLimitAlgorithm` beans when `RedisTemplateHelper` is present.

---

## 3. Minimum Configuration

Enable rate limiting and anti-replay on your Spring Boot application or configuration class:

```java
@SpringBootApplication
@EnableRateLimit(
    globalKeyGenerator = GlobalRateLimitKeyGenerator.BEAN_NAME, // Default global dimension
    max = 100,                                                  // Default bucket capacity / window limit
    rate = 20                                                   // Default refill / outflow rate per window
)
@EnableRepeatable(
    interval = 3000                                             // Default deduplication window in ms
)
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
```

> When using `@RateLimit(condition = "...")`, ensure `javac -parameters` is enabled at compile time (enabled by default in Spring Boot parent POMs) so method parameter names are discoverable.

---

## 4. Core API Guide

### 4.1 Three Built-in Rate-Limiting Algorithms

| Algorithm (`algorithm`) | Implementation                    | Parameters Used         | Backing Primitive             |
|-------------------------|-----------------------------------|-------------------------|-------------------------------|
| `tokenBucket` (default) | `TokenBucketRateLimitAlgorithm`   | `max`, `rate`           | Redis Lua Hash token bucket   |
| `slidingWindow`         | `SlidingWindowRateLimitAlgorithm` | `max`, `windowSeconds`  | Redis Lua ZSet sliding window |
| `leakyBucket`           | `LeakyBucketRateLimitAlgorithm`   | `rate`, `windowSeconds` | Redisson `RRateLimiter`       |

```java
@RestController
@RequestMapping("/api")
public class OrderController {

    // 1. Token bucket (default): capacity 100, refills 20 tokens/sec
    @RateLimit(max = 100, rate = 20)
    @GetMapping("/orders")
    public ResponseData<List<OrderVO>> listOrders() {
        return ResponseData.success(orderService.list());
    }

    // 2. Sliding window: max 5 calls per user per 60 seconds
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

    // 3. Leaky bucket: steady 3 requests per client IP per 10 seconds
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

### 4.2 Multi-Rule Composition (`@MultiRateLimit`) & Exemption (`@RateLimitIgnore`)

```java
@MultiRateLimit(rules = {
    // Rule 1: Global token bucket
    @RateLimit(keyGenerator = GlobalRateLimitKeyGenerator.BEAN_NAME, max = 500, rate = 100),
    // Rule 2: Per-user 60s sliding window
    @RateLimit(algorithm = "slidingWindow", keyGenerator = IdentityRateLimitKeyGenerator.BEAN_NAME,
               max = 10, windowSeconds = 60),
    // Rule 3: Per-IP 10s leaky bucket
    @RateLimit(algorithm = "leakyBucket", keyGenerator = IpRateLimitKeyGenerator.BEAN_NAME,
               rate = 20, windowSeconds = 10)
})
@PostMapping("/seckill")
public ResponseData<Void> seckill(@RequestBody SeckillRequest req) {
    seckillService.execute(req);
    return ResponseData.success();
}
```

> Annotate individual methods with `@RateLimitIgnore` to opt out of a class-level `@RateLimit`.
> Inside `@MultiRateLimit`, an uncontrolled rule or a `false` SpEL `condition` skips only that rule (`continue`) without aborting subsequent rules. Non-`tokenBucket` algorithms automatically append `:<algorithm>:<dim>` suffixes to Redis keys to avoid key overwrites or `WRONGTYPE` errors across combined rules.

### 4.3 Conditional Rate Limiting (Read-Only SpEL)

```java
// Apply rate limiting only to non-VIP requests
@RateLimit(max = 10, rate = 2, condition = "#request.vip == false")
@PostMapping("/query")
public ResponseData<String> query(@RequestBody QueryRequest request) {
    return ResponseData.success("ok");
}
```

> Security note: SpEL expressions evaluate inside `SimpleEvaluationContext.forReadOnlyDataBinding()`, permitting only read-only property/collection/map lookups and blocking arbitrary method invocations, constructors, and `T(...)` type expressions.

### 4.4 Anti-Duplicate Submission (`@Repeatable`)

```java
@Repeatable(interval = 5000, throwError = true)
@PostMapping("/orders")
public ResponseData<OrderVO> createOrder(@RequestBody CreateOrderRequest req) {
    return ResponseData.success(orderService.create(req));
}
```

- `interval`: deduplication window in milliseconds (defaults to `@EnableRepeatable#interval`)
- `throwError`: whether to throw a business exception on duplicate submission (default `true`)

### 4.5 Built-in Key Generators

| Bean Name (Constant)            | Scope                                            |
|---------------------------------|--------------------------------------------------|
| `globalRateLimitKeyGenerator`   | Application + class + method (default)           |
| `identityRateLimitKeyGenerator` | Current `userId` / `imei` from `UserContextUtil` |
| `ipRateLimitKeyGenerator`       | Client IP via `WebUtil.getHost()`                |

---

## 5. Advanced Usage / Extension Points

### 5.1 Custom Key Generator (`RateLimitKeyGenerator`)

For example, rate-limiting per tenant:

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

Reference it with `@RateLimit(keyGenerator = "tenantRateLimitKeyGenerator", ...)`.

### 5.2 Custom Algorithm (`RateLimitAlgorithm`)

Register a `RateLimitAlgorithm` bean under your algorithm name and reference it via `@RateLimit(algorithm = "fixedWindow")`:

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
        // Custom throttling logic
        return true;
    }
}
```

### 5.3 Dynamic Refresh (`cloudRefresh = true`)

When `@EnableRateLimit(cloudRefresh = true)` is set, implement a `RateLimitPropertiesCollect` bean. `RateLimitExecutor` builds and validates an immutable per-request `RateLimitProperties` snapshot to prevent concurrent mutation races.

### 5.4 Listening to `RateLimitTriggeredEvent`

When a request is throttled, `RateLimitExecutor` publishes `RateLimitTriggeredEvent` before throwing `BusinessException(LimitExceptionCode.RATE_LIMIT)`:

```java
@Component
public class RateLimitAlertListener {

    @EventListener
    public void onRateLimitTriggered(RateLimitTriggeredEvent event) {
        log.warn("Rate limit triggered: algorithm={}, key={}", event.getAlgorithm(), event.getKey());
    }
}
```

---

## 6. Interplay with Other Modules

| Module                               | How They Cooperate                                                                                                            |
|--------------------------------------|-------------------------------------------------------------------------------------------------------------------------------|
| `ddf-common-redis`                   | Supplies `RedisTemplateHelper` (token-bucket Lua, sliding-window Lua, Redisson leaky bucket) & `ApplicationNamedKeyGenerator` |
| `ddf-common-mvc`                     | Supplies `AopUtil` and `WebUtil` (annotation extraction and client IP resolution)                                             |
| `ddf-common-api`                     | Supplies `UserContextUtil` (identity key generation) and `BusinessException`                                                  |
| `ddf-common-starter-web` / `default` | Bundles this module; activate with `@EnableRateLimit` / `@EnableRepeatable`                                                   |

---

## 7. FAQ

**Q1: What is the execution order of the rate-limiting aspect?**  
`RateLimitAspect` runs at `@Order(Ordered.HIGHEST_PRECEDENCE + 20)`, ahead of `@Transactional`, ensuring throttled requests do not acquire DB connections or start transactions.

**Q2: Why does `slidingWindow` work when only `max` is set and `rate` is omitted?**  
Each algorithm overrides `RateLimitAlgorithm#isNotControlled(max, rate)` according to the parameters it actually uses: `slidingWindow` checks `max > 0`, `leakyBucket` checks `rate > 0`, and `tokenBucket` requires `max > 0 && rate > 0`.

**Q3: Can rate-limiting rules be unit-tested without Spring AOP or Redis?**  
Yes. All rule orchestration lives in `RateLimitExecutor`, which can be instantiated directly in plain JUnit tests with in-memory `RateLimitAlgorithm` and `RateLimitKeyGenerator` fakes.

---

## 8. References

- Source: `LimitAutoConfiguration.java`, `ratelimit/handler/RateLimitAspect.java`, `ratelimit/handler/RateLimitExecutor.java`
- Source: `ratelimit/algorithm/RateLimitAlgorithm.java`, `TokenBucketRateLimitAlgorithm.java`, `SlidingWindowRateLimitAlgorithm.java`, `LeakyBucketRateLimitAlgorithm.java`
- Source: `ratelimit/keygenerator/RateLimitKeyGenerator.java`, `ratelimit/event/RateLimitTriggeredEvent.java`, `repeatable/annotation/Repeatable.java`
