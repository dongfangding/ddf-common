# CLAUDE.md

## 模块简介

提供核心功能配置和工具类，是其他所有模块的基础依赖。

## 核心类

| 类路径                                                             | 功能                                         |
|-----------------------------------------------------------------|--------------------------------------------|
| `com.ddf.boot.common.core.config.GlobalProperties`              | 全局配置属性（支持 `@RefreshScope`）                 |
| `com.ddf.boot.common.core.crypto.GlobalCrypto`                  | 全局加解密器（AES/RSA，支持热刷新）                      |
| `com.ddf.boot.common.core.crypto.RequestSignatureVerifier`      | 请求验签器（时间戳防过期窗口 + 参数平铺摘要验签）                 |
| `com.ddf.boot.common.core.id.LocalIdGenerator`                  | 本地发号器（雪花算法，支持热刷新）                          |
| `com.ddf.boot.common.core.util.SecureUtil`                      | 纯无状态密码学原语工具（显式传密钥 AES/RSA/HMAC/BCrypt/MD5） |
| `com.ddf.boot.common.core.util.IdsUtil`                         | 本地雪花 ID 静态入口（动态委托 `LocalIdGenerator`）      |
| `com.ddf.boot.common.core.helper.ThreadBuilderHelper`           | 线程池构建器                                     |
| `com.ddf.boot.common.core.helper.SpringContextHolder`           | Spring 上下文持有者                              |
| `com.ddf.boot.common.core.authentication.TokenGenerator`        | 令牌签发器策略接口                                  |
| `com.ddf.boot.common.core.authentication.DefaultTokenGenerator` | 默认令牌签发器实现（注入 `GlobalCrypto`）               |
| `com.ddf.boot.common.core.event.LoginSuccessEvent`              | 登录成功事件                                     |
| `com.ddf.boot.common.core.event.TokenRefreshEvent`              | token 刷新事件                                 |
| `com.ddf.boot.common.core.event.LoginFailureEvent`              | 登录失败事件                                     |
| `com.ddf.boot.common.core.event.LogErrorEvent`                  | Log4j2 ERROR/FATAL 日志事件                    |
| `com.ddf.boot.common.core.event.LogErrorEventPayload`           | Log4j2 错误日志事件载荷                            |

## 使用说明

### 1. 全局配置

```yaml
customizer:
  infra:
    global-properties:
      snowflake-worker-id: 1           # 雪花算法 workerId
      snowflake-data-center-id: 1      # 雪花算法 dataCenterId
      rsa-private-key: "..."           # RSA 私钥（必须配置）
      rsa-public-key: "..."            # RSA 公钥（必须配置）
      aes-secret: "32位随机密钥"         # AES 密钥（必须配置）
```

### 2. 线程池构建

```java
// 构建默认线程池
ThreadPoolTaskExecutor executor = ThreadBuilderHelper.buildThreadExecutor(
    "custom",    // 线程名前缀
    60,          // 空闲线程存活时间（秒）
    100          // 队列容量
);

// 构建自定义线程池
ThreadPoolTaskExecutor customExecutor = ThreadBuilderHelper.buildThreadExecutor(
    "custom",
    10,          // 核心线程数
    20,          // 最大线程数
    60,          // 空闲线程存活时间
    100          // 队列容量
);
```

### 3. 加密工具

```java
// Spring Bean 场景：注入 GlobalCrypto（自动感知 GlobalProperties @RefreshScope 密钥热刷新）
String encrypted = globalCrypto.aesEncryptHex("明文");
String decrypted = globalCrypto.aesDecryptStr(encrypted);
String rsaBcd = globalCrypto.publicEncryptBcd(data);
String rsaPlain = globalCrypto.privateDecryptFromBcd(rsaBcd);

// 纯无状态原语（显式传密钥，零 Spring 依赖）
String rawEnc = SecureUtil.aesEncryptHexWithKey("明文", secret);
String encoded = SecureUtil.bCryptEncoder("password");
boolean matches = SecureUtil.bCryptMatch("password", encoded);
```

### 4. ID 生成

```java
// Spring Bean 场景：注入 LocalIdGenerator
long id = localIdGenerator.nextLongId();
String idStr = localIdGenerator.nextStrId();

// 非 Spring 托管场景（如 DTO 静态工厂）：使用 IdsUtil
String fallbackId = IdsUtil.getNextStrId();
```

## 认证扩展点

### TokenGenerator

默认注册 `DefaultTokenGenerator`（AES 加密 + 可选 TokenCache），接入方注入自定义 `TokenGenerator` Bean 即可替换（`@ConditionalOnMissingBean(TokenGenerator.class)`）：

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

### 认证事件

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

## 注意事项

1. **密钥配置**：生产环境必须通过配置中心管理密钥，禁止硬编码
2. **雪花算法**：多实例部署时确保 `workerId` 和 `dataCenterId` 唯一
3. **线程池**：使用 `ThreadBuilderHelper` 构建的线程池会自动注册优雅关闭
