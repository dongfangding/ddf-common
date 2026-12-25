# ddf-common-captcha

> 验证码模块。通过统一门面 `CaptchaHelper`、对称策略 SPI `CaptchaHandler` 与可替换存储 `CaptchaStorage`，整合 Google Kaptcha 与 AnJi-Plus 行为验证码，支持图形字符、数学表达式、滑块拼图和文字点选四种类型，并提供一次校验与服务端防重放二次核销闭环。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-captcha` 解决的是 **「防机器人刷接口与高敏操作人机核验」** 问题。

| 场景           | 典型问题                | 模块提供的能力                                              |
|--------------|---------------------|------------------------------------------------------|
| 登录 / 注册      | 暴力破解密码、批量恶意注册       | `TEXT` 字符 / `MATH` 数学表达式验证码                          |
| 短信验证码前置      | 恶意刷短信通道产生费用         | `PIC_SLIDE` 滑块拼图 / `CLICK_WORDS` 点选文字行为验证码           |
| 前后端分离防重放     | 一次前端通过后，业务提交被重放攻击   | `check()` 签发一次性凭证 + `serverSecondCheck()` 原子核销       |
| 单机 / 无 Redis | 本地测试或轻服务不希望强绑 Redis | 内置 `cache-type: local` 有界内存存储（`LocalCaptchaStorage`） |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-captcha</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. 最小化配置

配置前缀统一为 **`customizer.infra.captcha`**（对应 `CaptchaProperties`）：

```yaml
customizer:
  infra:
    captcha:
      cache-type: redis                    # 存储介质：redis（默认）或 local（内置有界本地内存）
      key-expired-seconds: 300             # 验证码及二次校验凭证有效期（秒，必须 > 0，默认 300）
      kaptcha:
        width: 200                         # 图片宽度，默认 200
        height: 50                         # 图片高度，默认 50
        content:
          length: 4                        # 字符长度，默认 4
          space: 2                         # 字符间距，默认 2
      aj:
        type: CLICKWORD                    # 默认行为验证码类型：BLOCKPUZZLE / CLICKWORD
        slip-offset: "5"                   # 滑块允许误差像素，默认 5
        interference-options: "2"          # 滑块干扰项（0/1/2）
        water-mark: ""                     # 右下角水印文字
```

> 当 `cache-type: redis` 时，需容器内已存在 `StringRedisTemplate` 与 `RedisTemplateHelper`（通常引入 `ddf-common-redis` 并配置 `spring.data.redis.*`）。
> 当 `cache-type: local` 时，自动装配有界内存实现 `LocalCaptchaStorage`（默认上限 `10,000` 条，自动清理过期与最旧条目），无需 Redis。

---

## 4. 核心 API 使用指南

### 4.1 生成验证码

```java
@RestController
@RequestMapping("/api/captcha")
public class CaptchaController {

    @Autowired
    private CaptchaHelper captchaHelper;

    @PostMapping("/generate")
    public ResponseData<CaptchaResult> generate(@RequestBody CaptchaRequest request) {
        // 支持 CaptchaType.TEXT / MATH / PIC_SLIDE / CLICK_WORDS（默认 MATH）
        CaptchaResult result = captchaHelper.generate(request);
        // CaptchaResult.verifyCode 标注了 @JsonIgnore，不会在序列化响应中泄露答案
        return ResponseData.success(result);
    }
}
```

### 4.2 一次校验（签发二次校验凭证）

`captchaHelper.check(...)` 校验失败会直接抛出 `BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING)` 并立即核销当前答案（防止暴力穷举）；校验成功则返回包含一次性凭证的 `CaptchaCheckResult`：

```java
@PostMapping("/check")
public ResponseData<CaptchaCheckResult> check(@RequestBody @Validated CaptchaCheckRequest request) {
    // 字符验证码不区分大小写，校验时原子取出并删除原答案
    CaptchaCheckResult checkResult = captchaHelper.check(request);
    // 返回 uuid + captchaVerification 给前端，供后续业务接口回传做服务端二次核销
    return ResponseData.success(checkResult);
}
```

### 4.3 业务接口服务端二次核销

在登录、发短信等核心业务接口中调用 `serverSecondCheck(...)`，原子比对并删除二次凭证，彻底防重放：

```java
@PostMapping("/api/auth/login")
public ResponseData<LoginVO> login(@RequestBody @Validated LoginRequest request) {
    captchaHelper.serverSecondCheck(
        CaptchaSecondCheckRequest.builder()
            .uuid(request.getCaptchaUuid())
            .captchaVerification(request.getCaptchaVerification())
            .build()
    );
    return ResponseData.success(authService.login(request));
}
```

### 4.4 支持的验证码类型

| 类型（`CaptchaType`） | 说明       | 底层引擎           | 校验输入（`CaptchaCheckRequest.verifyCode`） |
|-------------------|----------|----------------|----------------------------------------|
| `TEXT`            | 图形字符验证码  | Google Kaptcha | 用户输入的字符（不区分大小写）                        |
| `MATH`            | 数学表达式验证码 | Google Kaptcha | 算式计算结果                                 |
| `PIC_SLIDE`       | 滑块拼图验证码  | AnJi-Plus      | 滑块坐标 `pointJson`                       |
| `CLICK_WORDS`     | 文字点选验证码  | AnJi-Plus      | 点选坐标 `pointJson`                       |

---

## 5. 进阶用法 / 扩展点

### 5.1 自定义 `CaptchaHandler`（对称扩展）

所有内置处理器（`TextCaptchaHandler`、`MathCaptchaHandler`、两个 `AjCaptchaHandler`）均以 `@Order(Ordered.LOWEST_PRECEDENCE)` 注册。业务方注册同类型的自定义 `CaptchaHandler` Bean 时会优先被 `CaptchaHelper` 采纳：

```java
@Component
public class CustomTextCaptchaHandler implements CaptchaHandler {

    @Override
    public CaptchaType getCaptchaType() {
        return CaptchaType.TEXT;
    }

    @Override
    public CaptchaResult generate() {
        // 自定义生成逻辑并写入 CaptchaStorage
        return new CaptchaResult();
    }

    @Override
    public void verify(CaptchaCheckRequest request) {
        // 校验失败统一抛出 BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING)
    }
}
```

### 5.2 自定义存储介质（`CaptchaStorage`）

实现 `CaptchaStorage` 并注册为 Spring Bean 即可替换内置的 `RedisCaptchaStorage` / `LocalCaptchaStorage`。模块统一约定规范 Key 前缀：

- 一次校验答案 Key：`RUNNING:CAPTCHA:<id>`（单冒号规范）
- 二次校验凭证 Key：`RUNNING:CAPTCHA:<id>:verification`

### 5.3 监听校验事件（`CaptchaVerifyEvent`）

每次调用 `captchaHelper.check(...)` 无论成功或失败，均会发布 `CaptchaVerifyEvent`（包含 `uuid` 与 `success`），可用于审计与风控限流：

```java
@Component
public class CaptchaAuditListener {

    @EventListener
    public void onVerify(CaptchaVerifyEvent event) {
        if (!event.isSuccess()) {
            log.warn("验证码校验失败, uuid={}", event.getUuid());
        }
    }
}
```

---

## 6. 与其他模块协作

| 模块                 | 协作方式                                                                                                                     |
|--------------------|--------------------------------------------------------------------------------------------------------------------------|
| `ddf-common-api`   | 定义 `CaptchaType`、`CaptchaRequest`、`CaptchaCheckRequest`、`CaptchaSecondCheckRequest`、`CaptchaResult`、`CaptchaCheckResult` |
| `ddf-common-core`  | 提供 `LocalIdGenerator` 生成唯一标识与二次校验凭证                                                                                      |
| `ddf-common-redis` | `cache-type: redis` 时提供 `RedisTemplateHelper` 执行原子 Lua 核销脚本                                                              |

---

## 7. FAQ

**Q1：为什么前端返回的 `CaptchaResult` 里看不到 `verifyCode`？**  
`CaptchaResult.verifyCode` 标注了 `@JsonIgnore`，防止验证码明文答案通过 HTTP JSON 响应泄露给客户端。单测或诊断场景可调用 `captchaHelper.getVerifyCodeByToken(uuid)`。

**Q2：同一个验证码输错一次还能继续重试吗？**  
不能。`CaptchaStorage#consumeAnswer` 在校验时会原子取出并删除该答案（无论对错），避免攻击者对同一张验证码进行暴力枚举；校验失败后前端应重新拉取验证码。

**Q3：为什么 `customizer.infra.captcha.key-expired-seconds` 设为 `0` 或负数会启动/运行报错？**  
`CaptchaProperties` 对过期时间做了显式校验，必须为正整数（`> 0`），传 `null` 时自动回退默认值 `300` 秒。

**Q4：滑块 / 点选验证码图片自定义底图怎么配置？**  
通过 `customizer.infra.captcha.aj.jigsaw`（滑块底图路径）与 `customizer.infra.captcha.aj.pic-click`（点选底图路径）指定自定义 classpath 或磁盘目录即可。

---

## 8. 参考

- 源码：`helper/CaptchaHelper.java`、`config/CaptchaAutoConfiguration.java`、`properties/CaptchaProperties.java`
- 源码：`handler/CaptchaHandler.java`、`storage/CaptchaStorage.java`、`storage/RedisCaptchaStorage.java`、`storage/LocalCaptchaStorage.java`
- 源码：`event/CaptchaVerifyEvent.java`、`constants/CaptchaErrorCode.java`
