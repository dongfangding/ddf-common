# ddf-common-authentication

> Request authentication and anti-replay signing module. Provides an AES token authentication interceptor,
> anti-replay timestamp validation, request signature verification (delegated to `RequestSignatureVerifier`),
> user/MDC context binding, and pluggable lifecycle hooks.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-authentication` solves **"identity authentication, device validation, anti-replay signing, and context assembly before requests reach controllers"**.

| Scenario                       | Typical Problem                                                       | What This Module Provides                                                         |
|--------------------------------|-----------------------------------------------------------------------|-----------------------------------------------------------------------------------|
| Endpoint authentication        | Need unified token verification across HTTP APIs                      | `AuthenticateTokenFilter` intercepts and validates tokens automatically           |
| User context propagation       | Business layers need the current user everywhere                      | Populates `UserContextUtil` and SLF4J MDC, and cleans up after completion         |
| Anti-replay & tamper defense   | Mobile/public APIs need replay and parameter integrity checks         | Delegates timestamp window & signature verification to `RequestSignatureVerifier` |
| Real-time account state checks | Bans, force-logouts, and password resets must take effect immediately | `UserClaimService#getStoreUserInfo` + pluggable `TokenCache`                      |
| Gateway & direct-access compat | Missing gateway trace headers break log correlation                   | Falls back to `LocalIdGenerator`-generated `traceId` in MDC                       |

---

## 2. Maven Dependency

Direct dependency:

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-authentication</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> This module is bundled in both `ddf-common-starter-web` and `ddf-common-starter-default`. Authentication interception only activates when you explicitly annotate your application with `@EnableAuthenticate`.

Key dependency boundaries:

- `ddf-common-api`, `ddf-common-mvc` (transitively bringing `ddf-common-core`, which provides `TokenGenerator`, `GlobalCrypto`, and `RequestSignatureVerifier`)
- `spring-boot-starter-data-redis` (the default `TokenCacheImpl` uses lightweight `StringRedisTemplate` directly without pulling in `ddf-common-redis` / Redisson)
- `spring-cloud-context` (`<optional>true</optional>`, only needed when enabling `@RefreshScope`)

---

## 3. Minimum Configuration

### 3.1 Enable Authentication

Annotate your Spring Boot application or configuration class with `@EnableAuthenticate`:

```java
@SpringBootApplication
@EnableAuthenticate
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
```

### 3.2 Application Properties

```yaml
customizer:
  infra:
    authentication:
      auto-register-filter: true          # Auto-register AuthenticateTokenFilter on /**, default true
      token-header-name: ACCESS-TOKEN     # Token request header name, default ACCESS-TOKEN
      token-prefix: ""                    # Optional value prefix (e.g. "Bearer "), default empty
      credit-header-name: imei            # Device/credit header name, default imei
      expired-minute: 1440                # Token cache TTL in minutes
      sign-enabled: true                  # Enable request signature verification, default true
      sign-secret: your-32-char-secret-key # Signing secret (always configure a strong key in production)
      time-force-check-diff-minute: 10    # Allowed clock skew window in minutes, default 10
      ignores:                            # Paths skipping token verification (required headers & signing still apply)
        - /api/auth/login
        - /api/auth/register
        - /api/captcha/**
      open-ignores:                       # Open paths bypassing all checks (e.g. third-party webhooks)
        - /open/callback/**
        - /actuator/health
```

> `/error` is built-in as a system-ignored path. When `sign-enabled: false`, signature verification and request body/parameter pre-reading are skipped altogether.

### 3.3 Implement `UserClaimService` (Required)

When `@EnableAuthenticate` is enabled, register a `UserClaimService` bean to load fresh user state and optionally customize pre/post hooks:

```java
@Service
public class MyUserClaimService implements UserClaimService {

    @Autowired
    private UserService userService;

    @Override
    public UserClaim getStoreUserInfo(HttpServletRequest request, UserClaim tokenClaim) {
        User user = userService.getById(Long.valueOf(tokenClaim.getUserId()));
        if (user == null || user.isDisabled()) {
            return null; // Returning null throws USER_INFO_EXPIRED_OR_NOT_EXIST
        }
        return UserClaim.builder()
            .userId(String.valueOf(user.getId()))
            .username(user.getUsername())
            .credit(user.getLastLoginImei())
            .build();
    }

    @Override
    public ResponseData<Object> beforeTokenVerify(HttpServletRequest request, HttpServletResponse response,
            Map<String, String> clientHeaderMap, Map<String, String> customizeHeaderMap) {
        // Optional: returning a non-success ResponseData writes JSON directly and short-circuits
        return ResponseData.success(null);
    }

    @Override
    public ResponseData<Object> beforeDispatch(HttpServletRequest request, HttpServletResponse response,
            UserClaim userClaim, Map<String, String> headerMap, Map<String, String> customizeHeaderMap) {
        // Optional: final hook before controller dispatch; non-success also writes JSON and short-circuits
        return ResponseData.success(null);
    }
}
```

---

## 4. Core API Guide

### 4.1 Issue, Verify, and Refresh Tokens (`TokenGenerator`)

Token encryption/decryption and cache persistence are unified under `TokenGenerator` in `ddf-common-core` (default implementation: `DefaultTokenGenerator`, backed by `GlobalCrypto` + `TokenCache`):

```java
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Autowired
    private TokenGenerator tokenGenerator;

    @PostMapping("/login")
    public ResponseData<AuthenticateToken> login(@RequestBody LoginRequest request) {
        User user = authService.verifyPassword(request.getUsername(), request.getPassword());

        UserClaim claim = UserClaim.builder()
            .userId(String.valueOf(user.getId()))
            .username(user.getUsername())
            .credit(request.getImei())
            .build();

        // Issues an AES token, writes to TokenCache if present, and publishes LoginSuccessEvent
        AuthenticateToken token = tokenGenerator.createToken(claim);
        return ResponseData.success(token);
    }

    @PostMapping("/refresh")
    public ResponseData<Void> refresh() {
        // Extends token TTL in TokenCache and publishes TokenRefreshEvent
        tokenGenerator.refreshToken(UserContextUtil.getUserId(), UserContextUtil.getToken());
        return ResponseData.success();
    }
}
```

> `DefaultTokenGenerator.checkToken(token)` rejects decrypted claims with a blank `userId` (`UnauthorizedException(ILLEGAL_TOKEN)`) and validates cached tokens using constant-time comparison (`MessageDigest.isEqual`) when `TokenCache` is present.

### 4.2 Accessing User & Request Context

Once a request passes `AuthenticateTokenFilter`, retrieve context anywhere in the request thread via `UserContextUtil`:

```java
String userId = UserContextUtil.getUserId();
Long uid = UserContextUtil.getLongUserId();
UserClaim claim = UserContextUtil.getUserClaim();
String imei = UserContextUtil.getImei();
String clientIp = UserContextUtil.getClientIpFromGateway();
```

The interceptor also populates SLF4J `MDC` (`userId`, `traceId` — falling back to `LocalIdGenerator` when `trace_id_from_gateway` is absent — `clientIp`, and `imei`) and cleans both `UserContextUtil` and `MDC` in `afterCompletion`.

### 4.3 Interceptor Pipeline

```text
Request enters AuthenticateTokenFilter.preHandle
  ├── 1. System ignore (/error) or matches open-ignores → pass through immediately
  ├── 2. Validate required client headers (RequestHeaderEnum.getRequiredClientHeaders)
  ├── 3. Call UserClaimService.beforeTokenVerify (non-success writes JSON & short-circuits)
  ├── 4. Unless matched by ignores: strip tokenPrefix → TokenGenerator.checkToken → TokenCustomizeCheckService.customizeCheck
  │      (ignored paths fall back to UserClaim.getDefaultUser())
  ├── 5. Build server headers (including fallback traceId) & call UserClaimService.afterTokenVerifySuccess
  ├── 6. Parse nonce & delegate replay window check to RequestSignatureVerifier.verifyTimestamp
  ├── 7. If sign-enabled=true: parse JSON body or form params by Content-Type & delegate to RequestSignatureVerifier.verifySignature
  │      (invalid/wildcard MediaType or malformed JSON throws BusinessException(ILLEGAL_REQUEST))
  ├── 8. Call UserClaimService.beforeDispatch (non-success writes JSON & short-circuits)
  └── 9. Bind UserContextUtil & MDC; clean up in afterCompletion
```

---

## 5. Advanced Usage / Extension Points

### 5.1 Custom Token Checks (`TokenCustomizeCheckService`)

`DefaultTokenCheckServiceImpl` validates the `credit` header and delegates to `UserClaimService.getStoreUserInfo`. Register your own bean to replace it:

```java
@Component
public class CustomTokenCheckService implements TokenCustomizeCheckService {

    @Override
    public UserClaim customizeCheck(HttpServletRequest request, AuthenticateCheckResult result) {
        UserClaim claim = result.getUserClaim();
        // Custom role, tenant, or blacklist checks
        return claim;
    }
}
```

### 5.2 Custom Token Storage (`TokenCache` or `RedisTemplateSupport`)

- Register a custom `TokenCache` bean to replace the entire token storage strategy.
- Or keep `TokenCacheImpl` and register a `RedisTemplateSupport` bean to supply a dedicated `StringRedisTemplate`.

### 5.3 Custom Token Format (`TokenGenerator`)

Register a custom `TokenGenerator` bean to replace the default AES implementation (e.g. JWT or opaque tokens) without modifying the interceptor.

### 5.4 Manual Interceptor Ordering

Disable auto-registration when you need explicit ordering among multiple `HandlerInterceptor` beans:

```yaml
customizer:
  infra:
    authentication:
      auto-register-filter: false
```

```java
@Configuration
@RequiredArgsConstructor
public class CustomWebMvcConfig implements WebMvcConfigurer {

    private final AuthenticateTokenFilter authenticateTokenFilter;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authenticateTokenFilter)
            .addPathPatterns("/**")
            .order(10);
    }
}
```

### 5.5 Authentication Events

`DefaultTokenGenerator` and `AuthenticateTokenFilter` publish Spring application events:

- `LoginSuccessEvent` — token issued
- `LoginFailureEvent` — token check failed (carries `token` and `errorCode`)
- `TokenRefreshEvent` — token refreshed

```java
@EventListener
public void onLoginFailure(LoginFailureEvent event) {
    log.warn("Token verification failed, errorCode={}", event.getErrorCode());
}
```

---

## 6. Interplay with Other Modules

| Module                               | How They Cooperate                                                                                                            |
|--------------------------------------|-------------------------------------------------------------------------------------------------------------------------------|
| `ddf-common-api`                     | Defines `UserClaim`, `AuthenticateToken`, `AuthenticateCheckResult`, `UserContextUtil`, `RequestHeaderEnum`                   |
| `ddf-common-core`                    | Provides `TokenGenerator`, `DefaultTokenGenerator`, `GlobalCrypto`, `RequestSignatureVerifier`, `TokenCache`, and auth events |
| `ddf-common-mvc`                     | Supplies `WebUtil`, repeatable request-body wrapper, and global exception handling                                            |
| `spring-boot-starter-data-redis`     | Default `TokenCacheImpl` uses `StringRedisTemplate` directly without requiring Redisson                                       |
| `ddf-common-starter-web` / `default` | Bundles this module; activate on demand with `@EnableAuthenticate`                                                            |

---

## 7. FAQ

**Q1: What is the difference between `ignores` and `open-ignores`?**  
`ignores` skips only token validation (required headers, anti-replay timestamp, signing, and hooks still run — ideal for login/register). `open-ignores` short-circuits at the very top of the interceptor and skips all checks (ideal for webhooks and health endpoints).

**Q2: Does adding `ddf-common-starter-web` automatically intercept all requests?**  
No. `AuthenticateTokenFilter` is only registered when the application explicitly declares `@EnableAuthenticate`.

**Q3: Does disabling signing (`sign-enabled=false`) still read the request body?**  
No. `checkSign` returns immediately when `sign-enabled=false`, avoiding `Content-Type` parsing and body/parameter pre-reading.

**Q4: Why do `Content-Type: */*` or malformed JSON payloads fail with `ILLEGAL_REQUEST`?**  
As a strict input boundary during signature extraction, wildcard `MediaType` values and unparseable JSON bodies are rejected and mapped to `BusinessException(BaseErrorCallbackCode.ILLEGAL_REQUEST)`.

---

## 8. References

- Source: `annotation/EnableAuthenticate.java`, `config/AuthenticationAutoConfiguration.java`, `config/AuthenticationWebConfiguration.java`, `config/AuthenticationProperties.java`
- Source: `filter/AuthenticateTokenFilter.java`, `interfaces/UserClaimService.java`, `interfaces/TokenCustomizeCheckService.java`, `interfaces/impl/TokenCacheImpl.java`
- Related modules: [ddf-common-core](../ddf-common-core/README.md) · [ddf-common-mvc](../ddf-common-mvc/README.md)
