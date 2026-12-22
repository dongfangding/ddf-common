# CLAUDE.md

## 模块简介

提供基于 AES 加密 Token 的请求认证与验签拦截功能，支持 Token 生成、校验、刷新和用户上下文获取。

## 核心类

| 类路径                                                                  | 功能              |
|----------------------------------------------------------------------|-----------------|
| `com.ddf.boot.common.authentication.filter.AuthenticateTokenFilter`  | Token 认证与签名校验拦截器    |
| `com.ddf.boot.common.api.util.UserContextUtil`                       | 用户上下文工具          |
| `com.ddf.boot.common.core.authentication.TokenGenerator`             | 令牌签发器策略接口        |
| `com.ddf.boot.common.core.crypto.RequestSignatureVerifier`           | 请求验签器（复用 core）    |
| `com.ddf.boot.common.authentication.config.AuthenticationProperties` | 配置属性             |

## 使用说明

### 1. 启用认证

```java
@SpringBootApplication
@EnableAuthenticate  // 启用认证模块
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
```

### 2. 配置

```yaml
customizer:
  infra:
    authentication:
        auto-register-filter: true              # 是否自动注册认证拦截器（默认 true；false 时跳过注册）
        expired-minute: 60                      # Token 过期时间（分钟）
        token-header-name: "ACCESS-TOKEN"       # Token 请求头名称
        token-prefix: ""                        # Token 前缀
        sign-secret: "your-sign-secret"         # 签名密钥（必须配置）
        sign-enabled: true                      # 是否开启签名验证（默认开启；false 时不预读请求体）
        ignores:                                # 忽略认证的路径
          - /api/public/**
```

### 3. 获取当前用户

```java
// 获取用户 ID（String 与 Long 形态）
String userId = UserContextUtil.getUserId();
Long longUserId = UserContextUtil.getLongUserId();

// 获取用户 Claim
UserClaim userClaim = UserContextUtil.getUserClaim();

// 获取登录信息
String credit = UserContextUtil.getCredit();
String token = UserContextUtil.getRequestContext().getToken();
```

### 4. 手动生成 Token

```java
@Autowired
private TokenGenerator tokenGenerator;

public String createToken(String userId, String credit) {
    UserClaim claim = new UserClaim();
    claim.setUserId(userId);
    claim.setCredit(credit);
    claim.setVersion(System.currentTimeMillis());

    return tokenGenerator.createToken(claim).getToken();
}
```

### 5. 实现 Token 缓存

```java
@Component
public class MyTokenCache implements TokenCache {

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Override
    public void setToken(UserClaim userClaim, AuthenticateToken token) {
        String key = "auth:token:" + token.getToken();
        redisTemplate.opsForValue().set(key, token.getToken(),
            Duration.ofMinutes(60));
    }

    @Override
    public String getTokenKey(AuthenticateToken token) {
        return "auth:token:" + token.getToken();
    }
    // ... 其他方法
}
```

### 6. 自定义 Token 生成策略

模块默认注册 `DefaultTokenGenerator`（AES 加密 + 可选 TokenCache），接入方通过注入 `TokenGenerator` 类型的自定义 Bean 替换（`@ConditionalOnMissingBean`）：

```java
@Component
public class MyTokenGenerator implements TokenGenerator {

    @Override
    public AuthenticateToken createToken(UserClaim userClaim) {
        // 生成 token
    }

    @Override
    public UserClaim getUserClaim(String token) {
        // 解析 token
    }

    @Override
    public AuthenticateCheckResult checkToken(String token) {
        // 校验 token
    }

    @Override
    public void refreshToken(String userId, String token) {
        // 刷新 token
    }
}
```

> 请统一注入 `TokenGenerator`（默认实现 `DefaultTokenGenerator`）进行 Token 签发、解析与续期。

### 7. 认证生命周期事件

模块在登录/生成 token、刷新、失败时发布 Spring 事件，接入方用 `@EventListener` 订阅：

| 事件类（`com.ddf.boot.common.core.event` 包） | 触发时机          | 关键字段                |
|-----------------------------------------|---------------|---------------------|
| `LoginSuccessEvent`                     | 登录成功/生成 token | `userClaim`         |
| `TokenRefreshEvent`                     | token 刷新      | `userId`            |
| `LoginFailureEvent`                     | 认证失败          | `token`、`errorCode` |

```java
@EventListener
public void onLoginSuccess(LoginSuccessEvent event) {
    UserClaim userClaim = event.getUserClaim();
    // 记录登录日志等
}
```

## 认证流程

1. 客户端请求携带 `ACCESS-TOKEN` 请求头
2. `AuthenticateTokenFilter` 解析 Token
3. 校验 Token 有效性（加密校验 + Redis 校验）
4. 解析用户信息存入 `ThreadLocal`
5. 业务方法通过 `UserContextUtil` 获取用户
6. 过滤器链完成后清理 `ThreadLocal`

## 注意事项

1. **签名密钥与验签**：生产环境必须配置复杂的 `sign-secret`；`AuthenticateTokenFilter` 复用 `RequestSignatureVerifier` 校验时间戳窗口与签名，`userClaimService.beforeTokenVerify` 返回非成功 `ResponseData` 时直接写回 JSON 并短路拦截
2. **Token 加密**：使用 AES 加密 Token 内容，密钥来自 `GlobalProperties.aesSecret`（core 模块），需在 `customizer.infra.global-properties` 下配置
3. **并发安全与依赖**：`UserContextUtil` 使用 `ThreadLocal`，确保请求处理完成后清理；本模块直接依赖 `spring-boot-starter-data-redis`（不再传递依赖 `ddf-common-redis`）
4. **跨线程**：子线程无法继承父线程的 `ThreadLocal`，如需传递请手动处理
