# ddf-common-starter-web

> Aggregated starter for Spring Boot web applications. Bundles API protocols, core utilities, MVC infrastructure,
> rate limiting, and Log4j2 logging into a single dependency — ideal for lightweight web services that don't need
> database or governance extensions.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Starter

`ddf-common-starter-web` solves the **"quick-start lightweight web services"** problem.

| Scenario                               | Typical Problem                                                             | What This Starter Provides                                     |
|----------------------------------------|-----------------------------------------------------------------------------|----------------------------------------------------------------|
| Pure web gateway / BFF layer           | Need request forwarding, uniform response format, global exception handling | API protocols (`ResponseData`) + MVC global exception handling |
| Config-center / registry client        | No persistent storage needed, just management endpoints                     | Core utilities + rate limiting protection                      |
| File processing / compute microservice | Light business logic, no database dependency                                | Thread pools, encryption, ID generation, local cache           |
| Business with independent data layer   | Data layer uses another stack (e.g. MongoDB, PostgreSQL)                    | Web fundamentals, data layer is your choice                    |

**Not suitable for**: applications requiring JDBC / MySQL / Druid / MyBatis. Use `ddf-common-starter-default`
or add `ddf-common-data-mysql-starter` separately.

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-starter-web</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> Version is managed by the `ddf-common-dependency` BOM; no explicit version needed in business projects.

---

## 3. Included Modules & Capabilities

This starter aggregates the following modules. One dependency gives you all:

| Sub-module                  | Core Capability                                                                                                                                        | Auto-configuration                |
|-----------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------|-----------------------------------|
| `ddf-common-api`            | Uniform response `ResponseData`, business exception `BusinessException`, error-code interface `BaseCallbackCode`, predefined enums                     | None (pure protocol, no beans)    |
| `ddf-common-core`           | Hutool / Guava / Fastjson2 utilities, Spring context support, AES/MD5/SHA encryption, Snowflake IDs, local cache (Caffeine/Guava/Hutool), thread pools | `CoreAutoConfiguration`           |
| `ddf-common-mvc`            | Global exception handling (`GlobalExceptionProcessor`), i18n (`I18nMessageResolver`), `@RequestSign`, request body caching                             | `MvcAutoConfiguration`            |
| `ddf-common-authentication` | AES token interceptor, signature verification, `UserContextUtil`, pluggable `TokenCache`                                                               | `AuthenticationAutoConfiguration` |
| `ddf-common-limit`          | Token-bucket / sliding-window / leaky-bucket rate limiting (`@RateLimit`), anti-replay (`@Repeatable`)                                                 | `LimitAutoConfiguration`          |
| `ddf-common-log4j`          | Log4j2 + Disruptor async logging + `ErrorInterceptorAppender` (pair with `ddf-common-log4j-bom` for global Logback replacement)                        | None (dependency replacement)     |

**Not included**:

- Database access (JDBC / MySQL / Druid / MyBatis / PageHelper)
- Mail service (Mail / JavaMailSender)
- Actuator governance extensions (thread-pool metrics binding, etc.)

---

## 4. Minimum Configuration

After adding the dependency, the following capabilities work out of the box with zero extra config:

### 4.1 Uniform response format

Controllers explicitly return `ResponseData.success(...)` (no implicit response-body auto-wrapping, preserving downloads, Actuator, and webhook contracts):

```java
@RestController
public class DemoController {

    @GetMapping("/hello")
    public ResponseData<String> hello() {
        return ResponseData.success("world");
    }
}
```

### 4.2 Global exception handling

`BusinessException` thrown in the business layer is automatically caught and converted to a standard response:

```java
throw new BusinessException(BaseErrorCallbackCode.BAD_REQUEST);
// Output: {"code":400,"message":"Bad request","data":null}
```

### 4.3 Rate limiting

```java
@RateLimit(max = 100, rate = 60)
@GetMapping("/api/users")
public List<User> listUsers() {
    return userService.list();
}
```

### 4.4 Anti-replay

```java
@Repeatable(interval = 5000)
@PostMapping("/api/orders")
public Order createOrder(@RequestBody OrderRequest request) {
    return orderService.create(request);
}
```

### 4.5 User context

In requests that pass the interceptor chain, retrieve the current user via `UserContextUtil`:

```java
String userId = UserContextUtil.getUserId();
Long uid = UserContextUtil.getLongUserId();
String imei = UserContextUtil.getImei();
```

---

## 5. Advanced Usage / Extension Points

### 5.1 Layer on additional starters

After importing `ddf-common-starter-web`, add other capabilities as needed:

```xml
<!-- Add database support -->
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-data-mysql-starter</artifactId>
</dependency>

<!-- Add governance (Mail + Actuator) -->
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-governance-starter</artifactId>
</dependency>
```

### 5.2 Use `ddf-common-starter-default` for everything

If your business needs the full Web + MySQL + governance combo, use `ddf-common-starter-default` directly.
It equals `starter-web` + `data-mysql-starter` + `governance-starter`:

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-starter-default</artifactId>
</dependency>
```

### 5.3 Custom rate-limit key generator

Implement `RateLimitKeyGenerator` and register it as a Spring Bean to extend beyond the built-in global / identity / IP strategies:

```java
@Component("customRateLimitKeyGenerator")
public class CustomRateLimitKeyGenerator implements RateLimitKeyGenerator {
    @Override
    public String generateKey(JoinPoint joinPoint, RateLimit annotation, RateLimitProperties properties) {
        return ApplicationNamedKeyGenerator.genKey(
            getPrefix(),
            AopUtil.getJoinPointClass(joinPoint).getName(),
            AopUtil.getJoinPointMethod(joinPoint).getName()
        );
    }
}
```

Then reference it in `@RateLimit`:

```java
@RateLimit(keyGenerator = "customRateLimitKeyGenerator", max = 50, rate = 60)
```

### 5.4 Logging Stack: Global Log4j2 Lock-in or Restoring Logback

If your service adds other official `spring-boot-starter-*` dependencies, import **`ddf-common-log4j-bom` before `ddf-common-dependency`** in `<dependencyManagement>` to prevent Logback from re-entering the classpath:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-log4j-bom</artifactId>
            <version>${ddf-common.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-dependency</artifactId>
            <version>${ddf-common.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

If you prefer Spring Boot's default Logback (without importing `ddf-common-log4j-bom`), exclude `ddf-common-log4j`:

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-starter-web</artifactId>
    <exclusions>
        <exclusion>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-log4j</artifactId>
        </exclusion>
    </exclusions>
</dependency>
```

And restore the default logging starter:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-logging</artifactId>
</dependency>
```

---

## 6. Interplay with Other Modules

| Module                          | How They Cooperate                                                                                          |
|---------------------------------|-------------------------------------------------------------------------------------------------------------|
| `ddf-common-data-mysql-starter` | Adds database capabilities; complements `starter-web`                                                       |
| `ddf-common-governance-starter` | Adds Mail + Actuator governance                                                                             |
| `ddf-common-starter-default`    | Aggregates `starter-web` + database + governance; the full bundle                                           |
| `ddf-common-log4j-bom`          | Import first in `<dependencyManagement>` to lock Log4j2 globally                                            |
| `ddf-common-distributed-lock`   | Import separately for distributed locking (`ddf-common-redis` is already transitive via `ddf-common-limit`) |

---

## 7. FAQ

**Q1: Should I choose `starter-web` or `starter-default`?**

- Web + utilities + rate limiting only → `starter-web`
- Also need MySQL + Druid + Mail + Actuator → `starter-default`

**Q2: Does `starter-web` enforce token authentication automatically?**
No. Although `ddf-common-authentication` is bundled in `starter-web`, authentication interception only activates when the application declares `@EnableAuthenticate` (and can also be disabled via `customizer.infra.authentication.auto-register-filter=false`). Services using OAuth2 / Spring Security can simply omit `@EnableAuthenticate` or exclude the module.

**Q3: No logs after importing this starter?**
`ddf-common-log4j` excludes Logback; you must provide a `log4j2.xml` under `src/main/resources`.
See `ddf-common-log4j`'s `log4j2_demo.xml` for a reference configuration.

**Q4: Can I exclude just one sub-module from `starter-web`?**
Yes. For example, if you want web capabilities but not rate limiting:

```xml
<exclusions>
    <exclusion>
        <groupId>io.github.dongfangding</groupId>
        <artifactId>ddf-common-limit</artifactId>
    </exclusion>
</exclusions>
```

However, it's usually cleaner to import the underlying modules you actually need (e.g. `ddf-common-api` + `ddf-common-core` + `ddf-common-mvc`)
rather than excluding heavily from a starter.

**Q5: Does `starter-web` support service registries like Nacos or Eureka?**
This starter does not include registry clients. Add the corresponding Spring Cloud starter in your business project;
it does not conflict with `ddf-common-starter-web`.

---

## 8. References

- Source: `pom.xml`
- Sub-module docs: each sub-module's `CLAUDE.md` and `README.md`
- Spring Boot Starter mechanism: https://docs.spring.io/spring-boot/docs/current/reference/html/features.html#features.developing-auto-configuration
