# ddf-common-captcha

> Captcha module. Unifies Google Kaptcha and AnJi-Plus behavioral captchas behind a clean facade
> (`CaptchaHelper`), symmetric strategy SPI (`CaptchaHandler`), and pluggable storage (`CaptchaStorage`),
> supporting text, math expression, jigsaw slider, and click-word captchas with atomic one-time verification
> and server-side anti-replay second verification.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-captcha` solves **"anti-bot protection and human verification for sensitive actions"**.

| Scenario                          | Typical Problem                                       | What This Module Provides                                                        |
|-----------------------------------|-------------------------------------------------------|----------------------------------------------------------------------------------|
| Login / Registration              | Credential stuffing, bulk bot sign-ups                | `TEXT` character / `MATH` expression captchas                                    |
| Before SMS / email sending        | Bots draining SMS quotas                              | `PIC_SLIDE` jigsaw slider / `CLICK_WORDS` behavioral captchas                    |
| Replay defense on business submit | Frontend pass replayed against downstream submit APIs | `check()` issues a one-time token + `serverSecondCheck()` consumes it atomically |
| Single-node / Redis-less setups   | Local tests or lightweight apps don't want Redis      | Built-in `cache-type: local` bounded in-memory `LocalCaptchaStorage`             |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-captcha</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. Minimum Configuration

All properties live under **`customizer.infra.captcha`** (`CaptchaProperties`):

```yaml
customizer:
  infra:
    captcha:
      cache-type: redis                    # Storage backend: redis (default) or local (bounded in-memory)
      key-expired-seconds: 300             # Answer & second-check token TTL in seconds (must be > 0, default 300)
      kaptcha:
        width: 200                         # Image width, default 200
        height: 50                         # Image height, default 50
        content:
          length: 4                        # Code length, default 4
          space: 2                         # Character spacing, default 2
      aj:
        type: CLICKWORD                    # Default AnJi type: BLOCKPUZZLE / CLICKWORD
        slip-offset: "5"                   # Allowed slider pixel offset, default 5
        interference-options: "2"          # Slider interference options (0/1/2)
        water-mark: ""                     # Bottom-right watermark text
```

> With `cache-type: redis`, `StringRedisTemplate` and `RedisTemplateHelper` beans must be present (typically via `ddf-common-redis`).
> With `cache-type: local`, the module auto-wires `LocalCaptchaStorage` (bounded to `10,000` entries by default with TTL expiry and oldest-entry eviction) with no Redis required.

---

## 4. Core API Guide

### 4.1 Generate a Captcha

```java
@RestController
@RequestMapping("/api/captcha")
public class CaptchaController {

    @Autowired
    private CaptchaHelper captchaHelper;

    @PostMapping("/generate")
    public ResponseData<CaptchaResult> generate(@RequestBody CaptchaRequest request) {
        // Supports CaptchaType.TEXT / MATH / PIC_SLIDE / CLICK_WORDS (defaults to MATH)
        CaptchaResult result = captchaHelper.generate(request);
        // CaptchaResult.verifyCode is annotated with @JsonIgnore and never serialized to clients
        return ResponseData.success(result);
    }
}
```

### 4.2 First Verification (Issues Second-Check Token)

`captchaHelper.check(...)` throws `BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING)` on failure while atomically consuming the stored answer (preventing brute-force retries). On success, it returns a `CaptchaCheckResult` carrying a one-time `captchaVerification` token:

```java
@PostMapping("/check")
public ResponseData<CaptchaCheckResult> check(@RequestBody @Validated CaptchaCheckRequest request) {
    // Text captchas are normalized and matched case-insensitively; answer is consumed atomically
    CaptchaCheckResult checkResult = captchaHelper.check(request);
    // Return uuid + captchaVerification to the client for the subsequent business API call
    return ResponseData.success(checkResult);
}
```

### 4.3 Server-Side Second Verification (Anti-Replay)

Call `serverSecondCheck(...)` inside your login, SMS, or payment endpoint to atomically verify and delete the one-time token:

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

### 4.4 Supported Captcha Types

| Type (`CaptchaType`) | Description           | Engine         | Expected `CaptchaCheckRequest.verifyCode` |
|----------------------|-----------------------|----------------|-------------------------------------------|
| `TEXT`               | Character captcha     | Google Kaptcha | User-entered code (case-insensitive)      |
| `MATH`               | Arithmetic expression | Google Kaptcha | Evaluated numeric result                  |
| `PIC_SLIDE`          | Jigsaw slider         | AnJi-Plus      | Slider coordinate `pointJson`             |
| `CLICK_WORDS`        | Click-word sequence   | AnJi-Plus      | Click coordinate `pointJson`              |

---

## 5. Advanced Usage / Extension Points

### 5.1 Custom `CaptchaHandler` (Symmetric SPI)

All built-in handlers (`TextCaptchaHandler`, `MathCaptchaHandler`, and the two `AjCaptchaHandler` beans) are registered with `@Order(Ordered.LOWEST_PRECEDENCE)`. Registering a custom `CaptchaHandler` bean for the same `CaptchaType` takes precedence cleanly:

```java
@Component
public class CustomTextCaptchaHandler implements CaptchaHandler {

    @Override
    public CaptchaType getCaptchaType() {
        return CaptchaType.TEXT;
    }

    @Override
    public CaptchaResult generate() {
        // Custom generation logic persisted via CaptchaStorage
        return new CaptchaResult();
    }

    @Override
    public void verify(CaptchaCheckRequest request) {
        // Throw BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING) on failure
    }
}
```

### 5.2 Custom Storage (`CaptchaStorage`)

Implement `CaptchaStorage` and register it as a Spring bean to replace `RedisCaptchaStorage` / `LocalCaptchaStorage`. Canonical key conventions:

- Answer key: `RUNNING:CAPTCHA:<id>` (single-colon format)
- Second-check verification token key: `RUNNING:CAPTCHA:<id>:verification`

### 5.3 Verification Events (`CaptchaVerifyEvent`)

Every `captchaHelper.check(...)` invocation publishes `CaptchaVerifyEvent` (`uuid` + `success`) for auditing or risk-control hooks:

```java
@Component
public class CaptchaAuditListener {

    @EventListener
    public void onVerify(CaptchaVerifyEvent event) {
        if (!event.isSuccess()) {
            log.warn("Captcha verification failed, uuid={}", event.getUuid());
        }
    }
}
```

---

## 6. Interplay with Other Modules

| Module             | How They Cooperate                                                                                                                 |
|--------------------|------------------------------------------------------------------------------------------------------------------------------------|
| `ddf-common-api`   | Defines `CaptchaType`, `CaptchaRequest`, `CaptchaCheckRequest`, `CaptchaSecondCheckRequest`, `CaptchaResult`, `CaptchaCheckResult` |
| `ddf-common-core`  | Supplies `LocalIdGenerator` for generating captcha IDs and second-check verification tokens                                        |
| `ddf-common-redis` | Supplies `RedisTemplateHelper` for atomic Lua answer/token consumption when `cache-type: redis`                                    |

---

## 7. FAQ

**Q1: Why is `verifyCode` absent from the HTTP JSON response of `CaptchaResult`?**  
`CaptchaResult.verifyCode` is annotated with `@JsonIgnore` to prevent leaking plaintext answers to clients. For tests or diagnostics, use `captchaHelper.getVerifyCodeByToken(uuid)`.

**Q2: Can a user retry the same captcha after a wrong guess?**  
No. `CaptchaStorage#consumeAnswer` atomically removes the stored answer on every check (pass or fail) to prevent brute-force guessing; clients should fetch a fresh captcha on failure.

**Q3: Why does setting `key-expired-seconds` to `0` or a negative number fail?**  
`CaptchaProperties` enforces positive TTL values (`> 0`). Passing `null` falls back to the default `300` seconds.

**Q4: How do I customize background images for slider / click-word captchas?**  
Set `customizer.infra.captcha.aj.jigsaw` (slider images) and `customizer.infra.captcha.aj.pic-click` (click-word images) to your classpath or filesystem directories.

---

## 8. References

- Source: `helper/CaptchaHelper.java`, `config/CaptchaAutoConfiguration.java`, `properties/CaptchaProperties.java`
- Source: `handler/CaptchaHandler.java`, `storage/CaptchaStorage.java`, `storage/RedisCaptchaStorage.java`, `storage/LocalCaptchaStorage.java`
- Source: `event/CaptchaVerifyEvent.java`, `constants/CaptchaErrorCode.java`
