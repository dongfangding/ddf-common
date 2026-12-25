# ddf-common-third-party

> 第三方服务集成模块。聚焦阿里云 OSS（含 STS 临时授权）与阿里云 SMS 短信服务封装，
> 通过 `ExtAutoConfiguration` 自动装配。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-third-party` 解决的是 **"阿里云 OSS / SMS 接入的重复样板代码"** 问题。

| 场景          | 典型问题                                   | 模块提供的能力                                                             |
|-------------|----------------------------------------|---------------------------------------------------------------------|
| 阿里云 OSS/STS | 重复初始化 OSSClient / STS AssumeRole 与域名拼接 | `OssHelper`、`OssProperties`、`OssBeanAutoConfiguration`              |
| 短信验证码/通知    | 短信签名、模板与阿里云 SDK 调用散落在各业务中              | `SmsApi`、`AliYunSmsApiImpl`、`AliYunSmsHelper`、`AliYunSmsProperties` |
| 密文密钥管理      | 配置文件中保存密文 AK/SK                        | 基于 `GlobalCrypto` 的原子幂等 AES 解密                                      |

> 若需多云兼容的 S3 协议对象存储（MinIO / AWS S3 / OSS），请参考 `ddf-common-s3`。

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-third-party</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. 最小化配置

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
        sina-name: 你的短信签名
        template-code: SMS_123456
```

> 生产环境密钥建议通过环境变量或配置中心注入，不要在仓库中明文硬编码。

---

## 4. 核心 API

### 4.1 通过 `OssHelper` 获取 STS 凭证与对象地址

```java
@RequiredArgsConstructor
@Service
public class MediaService {

    private final OssHelper ossHelper;

    // 签发限定目录前缀的 STS 临时凭证
    public StsTokenResponse issueStsToken(StsTokenRequest request) {
        return ossHelper.getOssToken(request);
    }

    // 拼接对象真实访问地址（优先使用 cdnAddr，否则回落到主 Bucket 域名）
    public String getRealUrl(String objectKey) {
        return ossHelper.getOssObjectRealUrl(objectKey);
    }
}
```

### 4.2 通过 `SmsApi` / `AliYunSmsHelper` 发送短信

```java
@RequiredArgsConstructor
@Service
public class SmsService {

    private final SmsApi smsApi;

    public SmsSendResponse sendVerifyCode(String phone) {
        SmsSendRequest request = SmsSendRequest.builder()
                .phoneNumbers(phone)
                .build();
        // 未指定 templateParam 时，AliYunSmsHelper 自动生成 6 位随机验证码
        return smsApi.send(request);
    }
}
```

---

## 5. 扩展点

所有自动装配 Bean（`OSS`、`IAcsClient`、`OssHelper`、`AliYunSmsHelper`、`SmsApi`）均标注了
`@ConditionalOnMissingBean`，业务侧可直接定义同名/同类型自定义 Bean 覆盖默认实现。

---

## 6. 与其他模块协作

| 模块                | 协作方式                                                           |
|-------------------|----------------------------------------------------------------|
| `ddf-common-core` | `GlobalCrypto`（AES 密钥解密）、`ResourceUrlUtil`、`PreconditionUtil`  |
| `ddf-common-api`  | 统一异常体系（`BusinessException`、`ServerErrorException`）与 `JsonUtil` |

---

## 7. 参考

- 源码：`ExtAutoConfiguration`、`OssBeanAutoConfiguration`、`OssProperties`、`OssHelper`
- 源码：`SmsApi`、`AliYunSmsApiImpl`、`AliYunSmsProperties`、`AliYunSmsHelper`
- 阿里云 OSS 文档：https://help.aliyun.com/product/31815.html
