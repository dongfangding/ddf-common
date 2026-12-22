# CLAUDE.md

## 模块简介

第三方服务集成模块，提供阿里云 OSS（含 STS 临时授权）与阿里云 SMS 短信发送封装，自动装配入口为 `ExtAutoConfiguration`。

## 核心类

| 类路径                                                                     | 功能                    |
|-------------------------------------------------------------------------|-----------------------|
| `com.ddf.boot.common.ext.ExtAutoConfiguration`                          | 模块主自动配置入口             |
| `com.ddf.boot.common.ext.oss.config.OssBeanAutoConfiguration`           | OSS / STS 客户端与 Helper 装配 |
| `com.ddf.boot.common.ext.oss.config.OssProperties`                      | 阿里云 OSS 配置属性          |
| `com.ddf.boot.common.ext.oss.helper.OssHelper`                          | OSS / STS 临时凭证与访问路径工具 |
| `com.ddf.boot.common.ext.sms.SmsApi`                                    | 短信发送统一接口              |
| `com.ddf.boot.common.ext.sms.aliyun.AliYunSmsApiImpl`                   | 阿里云短信接口实现             |
| `com.ddf.boot.common.ext.sms.aliyun.config.AliYunSmsProperties`         | 阿里云 SMS 配置属性          |
| `com.ddf.boot.common.ext.sms.aliyun.helper.AliYunSmsHelper`             | 阿里云 SMS 发送工具类         |

## 使用说明

### OSS 与 SMS 配置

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

### 获取 OSS 临时凭证与发送短信

```java
@RequiredArgsConstructor
@Service
public class MediaService {
    private final OssHelper ossHelper;
    private final SmsApi smsApi;

    public StsTokenResponse issueUploadToken(StsTokenRequest request) {
        return ossHelper.getOssToken(request);
    }

    public SmsSendResponse sendCode(SmsSendRequest request) {
        return smsApi.send(request);
    }
}
```

## 注意事项

1. **密钥安全**：生产环境使用环境变量或配置中心管理密钥；若开启 `secret` / `secret-access-key`，需确保 `GlobalCrypto` Bean 已配置 `aes-secret`
2. **权限控制**：合理配置 RAM 角色与 Bucket 权限，STS 路径段禁止包含 `/`、`*`、`..` 等字符
3. **对象存储选型**：如需 S3 协议兼容的多云存储（MinIO / AWS S3 / OSS），优先考虑 `ddf-common-s3`
