# ddf-common-authentication

> 请求认证与防重放签名模块。提供基于 AES 加密 Token 的请求认证拦截器、防重放时间戳校验、请求签名验证（HMAC/MD5 委派 `RequestSignatureVerifier`）、用户上下文注入及可插拔的业务扩展钩子。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-authentication` 解决的是 **「Web 请求进入 Controller 前的身份认证、设备校验、防重放与上下文装配」** 问题。

| 场景       | 典型问题                | 模块提供的能力                                                |
|----------|---------------------|--------------------------------------------------------|
| 接口鉴权     | 需要统一校验 Token 有效性    | `AuthenticateTokenFilter` 自动拦截并校验 Token                |
| 用户上下文传递  | 业务层随处需要获取当前登录用户     | 自动注入 `UserContextUtil` 与日志 MDC，请求结束后自动清理               |
| 防重放与防篡改  | 移动端 / 开放接口需防参数篡改与重放 | 统一委派 `RequestSignatureVerifier` 校验时间戳窗口与请求签名           |
| 账号状态实时校验 | 封禁、踢下线、密码重置需立即生效    | `UserClaimService#getStoreUserInfo` + 可替换 `TokenCache` |
| 网关与直连兼容  | 缺失网关追踪头时需要链路追踪兜底    | 自动回退 `LocalIdGenerator` 生成 `traceId` 并写入 MDC           |

---

## 2. 依赖引入

直接依赖本模块：

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-authentication</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> 本模块已聚合在 `ddf-common-starter-web` 与 `ddf-common-starter-default` 中；引入任一聚合 starter 即可使用，且认证拦截器仅在显式标注 `@EnableAuthenticate` 后才会生效。

主要依赖边界：

- `ddf-common-api`、`ddf-common-mvc`（以及传递引入的 `ddf-common-core`，提供 `TokenGenerator`、`GlobalCrypto`、`RequestSignatureVerifier`）
- `spring-boot-starter-data-redis`（默认 `TokenCacheImpl` 仅依赖轻量 `StringRedisTemplate`，不再强依赖 `ddf-common-redis` / Redisson）
- `spring-cloud-context`（`<optional>true</optional>`，仅在使用 `@RefreshScope` 动态刷新时按需引入）

---

## 3. 最小化配置

### 3.1 开启认证

在 Spring Boot 启动类或配置类上添加 `@EnableAuthenticate`：

```java
@SpringBootApplication
@EnableAuthenticate
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
```

### 3.2 应用配置

```yaml
customizer:
  infra:
    authentication:
      auto-register-filter: true          # 是否自动将 AuthenticateTokenFilter 注册到 /**，默认 true
      token-header-name: ACCESS-TOKEN     # Token 请求头名称，默认 ACCESS-TOKEN
      token-prefix: ""                    # Token 值前缀（如 "Bearer "），默认为空
      credit-header-name: imei            # 设备/信用标识请求头名称，默认 imei
      expired-minute: 1440                # Token 缓存过期时间（分钟）
      sign-enabled: true                  # 是否开启请求验签，默认 true
      sign-secret: your-32-char-secret-key # 签名密钥（生产环境务必配置高强度密钥）
      time-force-check-diff-minute: 10    # 防重放时间窗口容差（分钟），默认 10
      ignores:                            # 忽略 Token 校验的路径（仍走必传头与签名校验）
        - /api/auth/login
        - /api/auth/register
        - /api/captcha/**
      open-ignores:                       # 开放路径（跳过全部认证、必传头与签名校验，如三方回调）
        - /open/callback/**
        - /actuator/health
```

> `/error` 为系统内置默认放行路径。若 `sign-enabled: false`，拦截器将直接跳过验签并避免不必要的请求体与参数预读取。

### 3.3 实现 `UserClaimService`（必需）

使用 `@EnableAuthenticate` 时，业务方必须注册一个 `UserClaimService` Bean，用于从数据库或缓存加载最新用户信息，并可按需实现各阶段拦截钩子：

```java
@Service
public class MyUserClaimService implements UserClaimService {

    @Autowired
    private UserService userService;

    @Override
    public UserClaim getStoreUserInfo(HttpServletRequest request, UserClaim tokenClaim) {
        User user = userService.getById(Long.valueOf(tokenClaim.getUserId()));
        if (user == null || user.isDisabled()) {
            return null; // 返回 null 时将抛出 USER_INFO_EXPIRED_OR_NOT_EXIST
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
        // 可选：返回非成功 ResponseData 将直接写出 JSON 响应并短路后续流程
        return ResponseData.success(null);
    }

    @Override
    public ResponseData<Object> beforeDispatch(HttpServletRequest request, HttpServletResponse response,
            UserClaim userClaim, Map<String, String> headerMap, Map<String, String> customizeHeaderMap) {
        // 可选：全部校验通过、进入 Controller 前的最终钩子；返回非成功同样直接写出 JSON 并短路
        return ResponseData.success(null);
    }
}
```

---

## 4. 核心 API 使用指南

### 4.1 签发、解析与续期 Token（`TokenGenerator`）

Token 加解密与缓存读写统一收口于 `ddf-common-core` 的 `TokenGenerator`（默认实现 `DefaultTokenGenerator`，基于 `GlobalCrypto` + `TokenCache`）：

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

        // 签发 AES Token，若容器存在 TokenCache 则同步写入缓存并发布 LoginSuccessEvent
        AuthenticateToken token = tokenGenerator.createToken(claim);
        return ResponseData.success(token);
    }

    @PostMapping("/refresh")
    public ResponseData<Void> refresh() {
        // 续期缓存中的 Token 并发布 TokenRefreshEvent
        tokenGenerator.refreshToken(UserContextUtil.getUserId(), UserContextUtil.getToken());
        return ResponseData.success();
    }
}
```

> `DefaultTokenGenerator.checkToken(token)` 会校验解密后的 `UserClaim` 及其 `userId` 非空（空白 `userId` 直接抛出 `UnauthorizedException(ILLEGAL_TOKEN)`），并在启用 `TokenCache` 时使用常量时间比对（`MessageDigest.isEqual`）验证服务端缓存 Token。

### 4.2 获取当前用户与请求上下文

请求通过 `AuthenticateTokenFilter` 后，业务代码任意位置可通过 `UserContextUtil` 获取上下文：

```java
String userId = UserContextUtil.getUserId();
Long uid = UserContextUtil.getLongUserId();
UserClaim claim = UserContextUtil.getUserClaim();
String imei = UserContextUtil.getImei();
String clientIp = UserContextUtil.getClientIpFromGateway();
```

同时拦截器会自动向 SLF4J `MDC` 写入以下字段（并在 `afterCompletion` 中清理，防止线程池串染）：

- `userId`、`traceId`（优先取网关头 `trace_id_from_gateway`，缺失时由 `LocalIdGenerator` 生成）、`clientIp`、`imei`

### 4.3 拦截器执行链路

```text
请求进入 AuthenticateTokenFilter.preHandle
  ├── 1. 系统放行（/error）或匹配 open-ignores → 直接放行
  ├── 2. 校验客户端必传头（RequestHeaderEnum.getRequiredClientHeaders）
  ├── 3. 执行 UserClaimService.beforeTokenVerify（返回失败则写出 JSON 短路）
  ├── 4. 未命中 ignores 时：剥离 tokenPrefix → TokenGenerator.checkToken → TokenCustomizeCheckService.customizeCheck
  │      （命中 ignores 时装配默认游客 UserClaim.getDefaultUser()）
  ├── 5. 生成服务端头（含 traceId 兜底）并回调 UserClaimService.afterTokenVerifySuccess
  ├── 6. 解析 nonce 并委派 RequestSignatureVerifier.verifyTimestamp 校验防重放窗口
  ├── 7. 若 sign-enabled=true：按 Content-Type 解析 JSON Body / 表单参数并委派 RequestSignatureVerifier.verifySignature
  │      （非法/通配 MediaType 或损坏 JSON 统一抛出 BusinessException(ILLEGAL_REQUEST)）
  ├── 8. 执行 UserClaimService.beforeDispatch（返回失败则写出 JSON 短路）
  └── 9. 写入 UserContextUtil 与 MDC；请求结束在 afterCompletion 统一清理
```

---

## 5. 进阶用法 / 扩展点

### 5.1 自定义 Token 扩展校验（`TokenCustomizeCheckService`）

默认实现 `DefaultTokenCheckServiceImpl` 会比对设备号（`credit`）并调用 `UserClaimService.getStoreUserInfo` 获取最新状态。注册自定义 Bean 即可替换：

```java
@Component
public class CustomTokenCheckService implements TokenCustomizeCheckService {

    @Override
    public UserClaim customizeCheck(HttpServletRequest request, AuthenticateCheckResult result) {
        UserClaim claim = result.getUserClaim();
        // 自定义角色、租户或黑名单校验
        return claim;
    }
}
```

### 5.2 自定义 Token 缓存介质（`TokenCache` 或 `RedisTemplateSupport`）

- 替换整套缓存逻辑：注册自定义 `TokenCache` Bean（例如接入本地缓存或独立鉴权中心）。
- 仅替换底层 Redis 客户端：保持默认 `TokenCacheImpl`，注册自定义 `RedisTemplateSupport` Bean 指定专用 `StringRedisTemplate`。

### 5.3 自定义 Token 生成算法（`TokenGenerator`）

注册自定义 `TokenGenerator` Bean 即可无缝替换默认的 AES 实现（例如切换为 JWT 或 Opaque Token），拦截器无需修改。

### 5.4 手动控制拦截器注册顺序

当工程中存在多个 `HandlerInterceptor` 且需要严格控制执行顺序时，可关闭自动注册并手动编排：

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

### 5.5 监听认证事件

`DefaultTokenGenerator` 与 `AuthenticateTokenFilter` 会在关键节点发布 Spring 事件：

- `LoginSuccessEvent`：签发 Token 成功
- `LoginFailureEvent`：Token 校验失败（携带 `token` 与 `errorCode`）
- `TokenRefreshEvent`：Token 续期成功

```java
@EventListener
public void onLoginFailure(LoginFailureEvent event) {
    log.warn("Token 校验失败, errorCode={}", event.getErrorCode());
}
```

---

## 6. 与其他模块协作

| 模块                                   | 协作方式                                                                                                       |
|--------------------------------------|------------------------------------------------------------------------------------------------------------|
| `ddf-common-api`                     | 定义 `UserClaim`、`AuthenticateToken`、`AuthenticateCheckResult`、`UserContextUtil`、`RequestHeaderEnum`         |
| `ddf-common-core`                    | 提供 `TokenGenerator`、`DefaultTokenGenerator`、`GlobalCrypto`、`RequestSignatureVerifier`、`TokenCache` 接口及认证事件 |
| `ddf-common-mvc`                     | 提供 `WebUtil`、请求体可重复读包装器以及全局异常处理                                                                            |
| `spring-boot-starter-data-redis`     | 默认 `TokenCacheImpl` 直接使用 `StringRedisTemplate`，无需引入 Redisson                                               |
| `ddf-common-starter-web` / `default` | 已聚合本模块，按需添加 `@EnableAuthenticate` 即可激活                                                                     |

---

## 7. FAQ

**Q1：`ignores` 和 `open-ignores` 有什么区别？**  
`ignores` 仅跳过 Token 解析（仍校验必传客户端头、防重放时间戳、签名以及前后置钩子，适合登录/注册接口）；`open-ignores` 在拦截器最顶部直接放行，跳过全部校验（适合三方异步回调、健康检查端点）。

**Q2：引入 `ddf-common-starter-web` 后会自动拦截所有请求吗？**  
不会。认证拦截器仅在应用显式标注 `@EnableAuthenticate` 时才会注册 `AuthenticateTokenFilter` Bean。

**Q3：关闭签名校验后还会读取请求体吗？**  
不会。当 `customizer.infra.authentication.sign-enabled=false` 时，`checkSign` 会直接返回，跳过 `Content-Type` 解析与请求体/参数提取。

**Q4：为什么传入 `Content-Type: */*` 或格式错误的 JSON 会返回非法请求？**  
出于安全边界约束，验签解析会拒绝通配符 `MediaType` 和无法反序列化的 JSON 载荷，统一映射为 `BusinessException(BaseErrorCallbackCode.ILLEGAL_REQUEST)`。

---

## 8. 参考

- 源码：`annotation/EnableAuthenticate.java`、`config/AuthenticationAutoConfiguration.java`、`config/AuthenticationWebConfiguration.java`、`config/AuthenticationProperties.java`
- 源码：`filter/AuthenticateTokenFilter.java`、`interfaces/UserClaimService.java`、`interfaces/TokenCustomizeCheckService.java`、`interfaces/impl/TokenCacheImpl.java`
- 关联模块：[ddf-common-core](../ddf-common-core/README.zh-CN.md) · [ddf-common-mvc](../ddf-common-mvc/README.zh-CN.md)
