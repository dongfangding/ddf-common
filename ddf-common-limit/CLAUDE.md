# CLAUDE.md

## 模块简介

提供接口限流和防重复提交功能，基于 Redis 实现。

## 核心类

| 类路径                                                                             | 功能                              |
|---------------------------------------------------------------------------------|---------------------------------|
| `com.ddf.boot.common.limit.ratelimit.handler.RateLimitAspect`                   | 限流切面                            |
| `com.ddf.boot.common.limit.repeatable.handler.RepeatAspect`                     | 防重复提交切面                         |
| `com.ddf.boot.common.limit.ratelimit.annotation.RateLimit`                      | 限流注解                            |
| `com.ddf.boot.common.limit.repeatable.annotation.Repeatable`                    | 防重复提交注解                         |
| `com.ddf.boot.common.limit.ratelimit.algorithm.RateLimitAlgorithm`              | 限流算法策略接口（消费 `RateLimitContext`） |
| `com.ddf.boot.common.limit.ratelimit.algorithm.TokenBucketRateLimitAlgorithm`   | 令牌桶算法（`tokenBucket`，默认）         |
| `com.ddf.boot.common.limit.ratelimit.algorithm.SlidingWindowRateLimitAlgorithm` | 滑动窗口算法（`slidingWindow`）         |
| `com.ddf.boot.common.limit.ratelimit.algorithm.LeakyBucketRateLimitAlgorithm`   | 漏桶算法（`leakyBucket`）             |
| `com.ddf.boot.common.limit.ratelimit.handler.RateLimitExecutor`                 | 限流深执行模块（不可变快照、受限缓存 SpEL、多规则编排）  |
| `com.ddf.boot.common.limit.ratelimit.event.RateLimitTriggeredEvent`             | 限流触发事件                          |

## 使用说明

### 1. 启用限流

```java
@SpringBootApplication
@EnableRateLimit  // 启用限流功能
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
```

### 2. 接口限流

```java
// 基础限流
@RateLimit(max = 100, rate = 1)
@GetMapping("/api/test")
public ResponseData<String> test() {
    return ResponseData.success("OK");
}

// 按 IP 限流
@RateLimit(
    max = 50,                             // 最大请求数
    rate = 10,                            // 填充速率
    keyGenerator = "ipRateLimitKeyGenerator"  // 按 IP 限流（bean name）
)
@GetMapping("/api/sensitive")
public ResponseData<String> sensitive() {
    return ResponseData.success("OK");
}

// 忽略限流（白名单）
@RateLimitIgnore
@GetMapping("/api/public")
public ResponseData<String> publicApi() {
    return ResponseData.success("OK");
}
```

### 3. 防重复提交

```java
// 启用防重复提交
@EnableRepeatable

// 在 Controller 方法上使用
@Repeatable(interval = 5, timeUnit = TimeUnit.SECONDS)
@PostMapping("/api/order")
public ResponseData<String> createOrder(@RequestBody OrderRequest request) {
    return ResponseData.success("下单成功");
}

// 忽略防重复提交
@RepeatableIgnore
@PostMapping("/api/query")
public ResponseData<String> query(@RequestBody QueryRequest request) {
    return ResponseData.success("查询成功");
}
```

### 4. 自定义 Key 生成

```java
// 实现 RateLimitKeyGenerator 接口
@Component
public class CustomRateLimitKeyGenerator implements RateLimitKeyGenerator {

    @Override
    public String buildKey(JoinPoint joinPoint, RateLimit rateLimit) {
        // 自定义限流 key 逻辑
        HttpServletRequest request = getRequest();
        return "custom:rate:" + request.getHeader("X-User-Id");
    }
}
```

## 限流算法

| 算法   | 说明        | 适用场景 |
|------|-----------|------|
| 滑动窗口 | 基于时间窗口的计数 | 平滑限流 |
| 令牌桶  | 固定速率生成令牌  | 突发流量 |
| 漏桶   | 以固定速率处理请求 | 平滑处理 |

### 5. 自定义限流算法

默认使用 `TokenBucketRateLimitAlgorithm`（bean name `tokenBucket`）。接入方实现 `RateLimitAlgorithm` 并注册 Bean，通过 `@RateLimit` 的 `algorithm()` 字段指定：

```java
@RateLimit(max = 100, rate = 10, algorithm = "myAlgorithm")
@GetMapping("/api/test")
public ResponseData<String> test() {
    return ResponseData.success("OK");
}
```

```java
@Component("myAlgorithm")
public class MyRateLimitAlgorithm implements RateLimitAlgorithm {

    @Override
    public String getAlgorithm() {
        return "myAlgorithm";
    }

    @Override
    public boolean tryAcquire(RateLimitContext context) {
        // 自定义限流逻辑，返回 false 表示被限流
        return true;
    }
}
```

### 6. 限流触发事件

限流触发时发布 `RateLimitTriggeredEvent`（key + algorithm），接入方用 `@EventListener` 订阅做告警/降级：

```java
@EventListener
public void onRateLimit(RateLimitTriggeredEvent event) {
    String key = event.getKey();
    String algorithm = event.getAlgorithm();
    // 告警或降级处理
}
```

## 配置说明

限流参数通过 `@RateLimit` 注解的属性配置（`max`/`rate`/`windowSeconds`/`keyGenerator`/`algorithm`/`condition`），
无独立的 YAML 配置前缀。`keyGenerator`、`algorithm` 的取值是策略 Bean 的 bean name（字符串）。

## 注意事项

1. **Redis Key 与维度隔离**：通过 `ApplicationNamedKeyGenerator` 带应用名前缀；非默认 `tokenBucket` 算法会自动追加维度隔离后缀（`slidingWindow` 追加 `:slidingWindow:<windowSeconds>s`，`leakyBucket` 追加 `:leakyBucket:<rate>_<windowSeconds>s`）；`@MultiRateLimit` 内配置多条 `tokenBucket` 规则时需使用不同 `keyGenerator` 避免键碰撞
2. **SpEL 条件受限求值**：`@RateLimit(condition = ...)` 使用只读 `SimpleEvaluationContext.forReadOnlyDataBinding()` 并缓存 `Expression`，仅支持属性读取与基础运算，**禁止**方法调用与 `T(...)` 类型引用
3. **切面优先级**：`RateLimitAspect` 标注 `@Order(Ordered.HIGHEST_PRECEDENCE + 20)`，位于 `@RequestSign` 之后、事务/缓存切面之前；`LimitAutoConfiguration` 仅在容器存在 `RedisTemplateHelper` 时条件装配
4. **白名单与分布式**：通过 `@RateLimitIgnore` 或 `@RepeatableIgnore` 跳过限制；基于 Redis 实现，支持分布式环境
