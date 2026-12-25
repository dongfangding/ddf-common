# ddf-common-starter-default

> Default business scenario aggregated starter. Bundles web fundamentals, MySQL data access,
> and governance extensions into a single dependency — the recommended first choice for typical Spring Boot business applications.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Starter

`ddf-common-starter-default` solves the **"one-stop foundational capabilities for business applications"** problem.

| Scenario                             | Typical Problem                                                 | What This Starter Provides                |
|--------------------------------------|-----------------------------------------------------------------|-------------------------------------------|
| Conventional monolith / microservice | Repeating web, DB, and governance imports for every new project | One dependency, everything ready          |
| CRUD backend service                 | Needs uniform response format + database + email alerts         | Full out-of-the-box foundation            |
| Rapid prototyping                    | Don't want to spend time on dependency configuration            | Import and go, focus on business logic    |
| Small-to-medium teams                | Limited manpower to maintain foundational components            | Unified versions, behaviors, and upgrades |

**Not suitable for**:

- Pure web gateway / database-less services → use `ddf-common-starter-web`
- Non-MySQL databases (PostgreSQL, Oracle, MongoDB, etc.) → use `ddf-common-starter-web` + custom data layer
- Web + DB only, no Mail / Actuator needed → use `ddf-common-starter-web` + `ddf-common-data-mysql-starter`

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-starter-default</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> Version is managed by the `ddf-common-dependency` BOM; no explicit version needed in business projects.

---

## 3. Included Modules & Capabilities

This starter aggregates three lower-level starters:

### 3.1 `ddf-common-starter-web` (Web foundation)

| Sub-module                  | Core Capability                                                                                                 |
|-----------------------------|-----------------------------------------------------------------------------------------------------------------|
| `ddf-common-api`            | Uniform response `ResponseData`, business exception `BusinessException`, error-code system                      |
| `ddf-common-core`           | Utilities (Hutool/Guava/Fastjson2), encryption, Snowflake IDs, local cache, thread pools                        |
| `ddf-common-mvc`            | Global exception handling (`GlobalExceptionProcessor`), i18n, `@RequestSign`, repeatable body caching           |
| `ddf-common-authentication` | AES token interceptor, anti-replay signing, `UserContextUtil`, pluggable `TokenCache` (`@EnableAuthenticate`)   |
| `ddf-common-limit`          | Token-bucket / sliding-window / leaky-bucket `@RateLimit`, anti-replay `@Repeatable` (pulls `ddf-common-redis`) |
| `ddf-common-log4j`          | Log4j2 + Disruptor async logging (pair with `ddf-common-log4j-bom` to replace Logback globally)                 |

### 3.2 `ddf-common-data-mysql-starter` (Data access)

| Capability            | Description                                                                          |
|-----------------------|--------------------------------------------------------------------------------------|
| JDBC + MySQL driver   | `spring-boot-starter-jdbc` + `mysql-connector-j`                                     |
| Druid connection pool | `druid-spring-boot-3-starter`, defaults `usePingMethod` to `false` for compatibility |
| MyBatis               | `mybatis-spring-boot-starter`                                                        |
| PageHelper pagination | `pagehelper-spring-boot-starter` + `PageHelperUtil` pagination bridge                |

### 3.3 `ddf-common-governance-starter` (Governance)

| Capability          | Description                                                                                                   |
|---------------------|---------------------------------------------------------------------------------------------------------------|
| Mail service        | `MailService` / `DefaultMailService` / `MailUtil`, conditionally registered (requires `spring.mail.*` config) |
| Thread-pool metrics | `ThreadPoolMetricsBinder` auto-scans thread-pool beans and binds to Micrometer                                |

---

## 4. Minimum Configuration

### 4.1 Database configuration

```yaml
spring:
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/mydb?useUnicode=true&characterEncoding=utf-8&serverTimezone=Asia/Shanghai
    username: root
    password: your-password
    driver-class-name: com.mysql.cj.jdbc.Driver
  mail:
    host: smtp.example.com
    username: no-reply@example.com
    password: your-password
    port: 587

customizer:
  data:
    mysql:
      enabled: true
      druid:
        use-ping-method: false
  governance:
    mail:
      enabled: true
```

> If `spring.mail.*` is not configured, `MailService` will not be registered. Importing the starter remains safe and will not fail.

### 4.2 Uniform response format (explicit `ResponseData`)

Controllers explicitly return `ResponseData.success(...)` (no implicit response-body auto-wrapping, preserving file downloads, Actuator endpoints, and third-party webhook contracts):

```java
@RestController
public class UserController {

    @GetMapping("/users/{id}")
    public ResponseData<User> getUser(@PathVariable Long id) {
        return ResponseData.success(userService.getById(id));
    }
}
```

### 4.3 Business exceptions

```java
@Service
public class OrderService {
    public Order create(OrderRequest request) {
        if (request.getAmount() == null) {
            throw new BusinessException(BaseErrorCallbackCode.BAD_REQUEST);
        }
        // ...
    }
}
```

### 4.4 Rate limiting

```java
@RateLimit(max = 100, rate = 60)
@GetMapping("/api/orders")
public List<Order> listOrders() {
    return orderService.list();
}
```

### 4.5 Anti-replay

```java
@Repeatable(interval = 5000)
@PostMapping("/api/orders")
public Order createOrder(@RequestBody OrderRequest request) {
    return orderService.create(request);
}
```

### 4.6 Sending mail

```java
@Service
public class AlertService {
    @Autowired
    private MailService mailService;

    public void sendAlert(String message) {
        mailService.sendMimeMail(new String[]{"admin@example.com"}, "System Alert", message);
    }
}
```

---

## 5. Advanced Usage / Extension Points

### 5.1 Starter selection decision tree

```
Need database?
├── No → ddf-common-starter-web
└── Yes → Need Mail / Actuator?
    ├── No → ddf-common-starter-web + ddf-common-data-mysql-starter
    └── Yes → ddf-common-starter-default (recommended)
```

### 5.2 Layer additional modules on top of `starter-default`

```xml
<!-- Add Redis cache -->
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-redis</artifactId>
</dependency>

<!-- Add distributed lock -->
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-distributed-lock</artifactId>
</dependency>

<!-- Add distributed ID -->
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-ids-service</artifactId>
</dependency>
```

### 5.3 Logging Stack: Global Log4j2 Lock-in or Restoring Logback

#### Recommended: Lock Log4j2 Globally with `ddf-common-log4j-bom`

If your application declares additional official `spring-boot-starter-*` dependencies alongside `ddf-common-starter-default`, Maven's nearest-definition mediation may re-introduce `spring-boot-starter-logging` (Logback). Import **`ddf-common-log4j-bom` before `ddf-common-dependency`** in `<dependencyManagement>` to globally neutralize Logback across all Spring Boot starters:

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

#### Optional: Exclude Log4j2 and Restore Logback

If your business prefers Spring Boot's default Logback (without importing `ddf-common-log4j-bom`):

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-starter-default</artifactId>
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

### 5.4 Customize thread-pool metric scanning

`ThreadPoolMetricsBinder` defaults to matching bean names ending in `*Executor`, `*Pool`, or `*Scheduler`. To customize scan patterns:

```yaml
customizer:
  governance:
    observability:
      thread-pool:
        include-bean-name-patterns:
          - "*Pool*"
          - "*Executor*"
        exclude-bean-name-patterns:
          - "applicationTaskExecutor"
```

---

## 6. Interplay with Other Modules

| Module                          | How They Cooperate                                                              |
|---------------------------------|---------------------------------------------------------------------------------|
| `ddf-common-starter-web`        | Web foundation inside `starter-default` (includes auth, limit, and Log4j2)      |
| `ddf-common-data-mysql-starter` | Data layer inside `starter-default` (JDBC/MySQL/Druid/MyBatis/PageHelper)       |
| `ddf-common-governance-starter` | Governance layer inside `starter-default` (Mail + Actuator thread-pool metrics) |
| `ddf-common-log4j-bom`          | Import first in `<dependencyManagement>` to lock Log4j2 globally                |
| `ddf-common-distributed-lock`   | Layer on top for Redisson / Zookeeper distributed locks                         |
| `ddf-common-ids-service`        | Layer on top for Snowflake / segment distributed ID generation                  |

---

## 7. FAQ

**Q1: What's the difference between `starter-default` and `starter-web`?**

- `starter-web` = Web fundamentals (API + Core + MVC + Authentication + Limit + Log4j2)
- `starter-default` = `starter-web` + MySQL data layer (incl. PageHelper) + governance (Mail + Actuator thread-pool metrics)

**Q2: I don't want Druid; how do I switch to HikariCP?**
`ddf-common-data-mysql-starter` imports Druid by default. To use HikariCP:

1. Exclude `druid-spring-boot-3-starter`
2. Configure `spring.datasource.type=com.zaxxer.hikari.HikariDataSource` in `application.yml`

**Q3: Will it fail if I don't configure `spring.mail.*`?**
No. `MailService` is conditionally registered — it only instantiates when both `JavaMailSender` and `MailProperties` beans exist.
Other capabilities are completely unaffected.

**Q4: Can I import both `starter-default` and `starter-web`?**
You can, but it's not recommended because `starter-default` already includes `starter-web`. The duplicate import only adds redundant resolution and won't cause conflicts.

**Q5: How do I see exactly which dependencies this starter pulls in?**

```bash
cd ddf-common-starter-default && mvn dependency:tree
```

Or inspect the dependency tree in your IDE's Maven panel.

---

## 8. References

- Source: `pom.xml`
- Sub-module docs: each sub-module's `CLAUDE.md` and `README.md`
- Example project: `examples/minimal-web-service/`
