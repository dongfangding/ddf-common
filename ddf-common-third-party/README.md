# ddf-common-third-party

> Third-party service integration module. Currently focused on Alibaba Cloud OSS (including STS temporary credentials)
> and Alibaba Cloud SMS services, auto-configured through `ExtAutoConfiguration`.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-third-party` solves the **"repeated boilerplate when integrating Alibaba Cloud OSS / SMS"** problem.

| Scenario                        | Typical Problem                                                              | What the Module Provides                                               |
|---------------------------------|------------------------------------------------------------------------------|------------------------------------------------------------------------|
| Alibaba Cloud OSS & STS         | Repeated OSSClient / STS AssumeRole setup and URL concatenation              | `OssHelper`, `OssProperties`, `OssBeanAutoConfiguration`               |
| SMS verification / notification | SMS signatures, templates, and Alibaba Cloud SDK calls scattered across apps | `SmsApi`, `AliYunSmsApiImpl`, `AliYunSmsHelper`, `AliYunSmsProperties` |
| Encrypted cloud credentials     | AK/SK stored encrypted in config files                                       | Atomic idempotent AES decryption via `GlobalCrypto`                    |

> For S3-compatible multi-cloud object storage (MinIO / AWS S3 / OSS), see `ddf-common-s3`.

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-third-party</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. Minimum Configuration

```yaml
customizer:
  infra:
    ext:
      oss:
        enable: true
        secret: false
        endpoint: https://oss-cn-hangzhou.aliyuncs.com
        access-key-id: ${OSS_ACCESS_KEY_ID}
        access-key-secret: ${OSS_ACCESS_KEY_SECRET}
        sts-endpoint: sts.cn-hangzhou.aliyuncs.com
        role-arn: acs:ram::123456:role/oss-sts
        role-session-name: app-session
        buckets:
          - bucket-name: my-bucket
            bucket-endpoint: https://my-bucket.oss-cn-hangzhou.aliyuncs.com
            primary: true
      sms:
        enable: true
        secret-access-key: false
        access-key-id: ${SMS_ACCESS_KEY_ID}
        access-key-secret: ${SMS_ACCESS_KEY_SECRET}
        sina-name: YourSmsSign
        template-code: SMS_123456
```

> In production, inject keys via environment variables or a config center; never hardcode plaintext credentials.

---

## 4. Core API

### 4.1 OSS & STS via `OssHelper`

```java
@RequiredArgsConstructor
@Service
public class MediaService {

    private final OssHelper ossHelper;

    // Issue STS temporary upload credentials scoped to a generated object prefix
    public StsTokenResponse issueStsToken(StsTokenRequest request) {
        return ossHelper.getOssToken(request);
    }

    // Build full access URL (prefers cdnAddr when configured, otherwise primary bucket endpoint)
    public String getRealUrl(String objectKey) {
        return ossHelper.getOssObjectRealUrl(objectKey);
    }
}
```

### 4.2 Send SMS via `SmsApi` / `AliYunSmsHelper`

```java
@RequiredArgsConstructor
@Service
public class SmsService {

    private final SmsApi smsApi;

    public SmsSendResponse sendVerifyCode(String phone) {
        SmsSendRequest request = SmsSendRequest.builder()
                .phoneNumbers(phone)
                .build();
        // When templateParam is blank, AliYunSmsHelper automatically generates a 6-digit random code
        return smsApi.send(request);
    }
}
```

---

## 5. Extension Points

All auto-configured beans (`OSS`, `IAcsClient`, `OssHelper`, `AliYunSmsHelper`, `SmsApi`) carry
`@ConditionalOnMissingBean`, so business applications can override any single bean without disabling
the entire module.

---

## 6. Interplay with Other Modules

| Module            | How They Cooperate                                                                |
|-------------------|-----------------------------------------------------------------------------------|
| `ddf-common-core` | `GlobalCrypto` (AES credential decryption), `ResourceUrlUtil`, `PreconditionUtil` |
| `ddf-common-api`  | Unified exceptions (`BusinessException`, `ServerErrorException`) and `JsonUtil`   |

---

## 7. References

- Source: `ExtAutoConfiguration`, `OssBeanAutoConfiguration`, `OssProperties`, `OssHelper`
- Source: `SmsApi`, `AliYunSmsApiImpl`, `AliYunSmsProperties`, `AliYunSmsHelper`
- Alibaba Cloud OSS docs: https://help.aliyun.com/product/31815.html
