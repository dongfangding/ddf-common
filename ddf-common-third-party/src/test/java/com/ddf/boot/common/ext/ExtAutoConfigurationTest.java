package com.ddf.boot.common.ext;

import com.aliyun.oss.OSS;
import com.aliyuncs.IAcsClient;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.GlobalCrypto;
import com.ddf.boot.common.ext.oss.config.OssBeanAutoConfiguration;
import com.ddf.boot.common.ext.oss.config.OssProperties;
import com.ddf.boot.common.ext.oss.helper.OssHelper;
import com.ddf.boot.common.ext.sms.SmsApi;
import com.ddf.boot.common.ext.sms.aliyun.config.AliYunSmsProperties;
import com.ddf.boot.common.ext.sms.aliyun.helper.AliYunSmsHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Configurable;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.AutoConfigureOrder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtAutoConfiguration} 与 {@link OssBeanAutoConfiguration} 装配及退让测试。
 */
class ExtAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExtAutoConfiguration.class));

    @Test
    @DisplayName("OssBeanAutoConfiguration 应使用 @Configuration(proxyBeanMethods = false)，不再使用 @Configurable 或 @AutoConfigureOrder")
    void shouldUseConfigurationAnnotationWithoutConfigurableOrAutoConfigureOrder() {
        Configuration configuration = OssBeanAutoConfiguration.class.getAnnotation(Configuration.class);
        assertThat(configuration).isNotNull();
        assertThat(configuration.proxyBeanMethods()).isFalse();
        assertThat(OssBeanAutoConfiguration.class.isAnnotationPresent(Configurable.class)).isFalse();
        assertThat(OssBeanAutoConfiguration.class.isAnnotationPresent(AutoConfigureOrder.class)).isFalse();
    }

    @Test
    @DisplayName("默认关闭 OSS 时仅装配 SMS 相关 Bean，不创建 OSS 客户端")
    void shouldSkipOssBeansWhenOssDisabled() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AliYunSmsHelper.class);
            assertThat(context).hasSingleBean(SmsApi.class);
            assertThat(context).doesNotHaveBean(OSS.class);
            assertThat(context).doesNotHaveBean(IAcsClient.class);
            assertThat(context).doesNotHaveBean(OssHelper.class);
        });
    }

    @Test
    @DisplayName("开启 OSS 与密钥加密时应自动解密且不受外部配置 decrypted=true 绕过")
    void shouldRegisterOssBeansAndIgnoreExternalDecryptedPropertyBinding() {
        GlobalProperties globalProperties = new GlobalProperties();
        globalProperties.setAesSecret("1234567890abcdef");
        GlobalCrypto crypto = new GlobalCrypto(globalProperties);
        String encAk = crypto.aesEncryptHex("real-oss-ak");
        String encSk = crypto.aesEncryptHex("real-oss-sk");

        contextRunner
                .withBean(GlobalCrypto.class, () -> crypto)
                .withPropertyValues(
                        "customizer.infra.ext.oss.enable=true",
                        "customizer.infra.ext.oss.secret=true",
                        "customizer.infra.ext.oss.decrypted=true",
                        "customizer.infra.ext.oss.access-key-id=" + encAk,
                        "customizer.infra.ext.oss.access-key-secret=" + encSk,
                        "customizer.infra.ext.oss.endpoint=https://oss-cn-hangzhou.aliyuncs.com",
                        "customizer.infra.ext.oss.sts-endpoint=sts.cn-hangzhou.aliyuncs.com",
                        "customizer.infra.ext.oss.role-arn=acs:ram::123456:role/test",
                        "customizer.infra.ext.oss.buckets[0].bucket-name=demo-bucket",
                        "customizer.infra.ext.oss.buckets[0].bucket-endpoint=https://demo-bucket.oss-cn-hangzhou.aliyuncs.com",
                        "customizer.infra.ext.oss.buckets[0].primary=true"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OSS.class);
                    assertThat(context).hasSingleBean(IAcsClient.class);
                    assertThat(context).hasSingleBean(OssHelper.class);
                    OssProperties ossProperties = context.getBean(OssProperties.class);
                    assertThat(ossProperties.getAccessKeyId()).isEqualTo("real-oss-ak");
                    assertThat(ossProperties.getAccessKeySecret()).isEqualTo("real-oss-sk");
                });
    }

    @Test
    @DisplayName("用户自定义 OSS 与 SMS Bean 存在时，自动配置应通过 @ConditionalOnMissingBean 退让")
    void shouldBackOffWhenCustomBeansExist() {
        contextRunner
                .withUserConfiguration(CustomExtBeansConfiguration.class)
                .withPropertyValues(
                        "customizer.infra.ext.oss.enable=true",
                        "customizer.infra.ext.oss.access-key-id=ak",
                        "customizer.infra.ext.oss.access-key-secret=sk",
                        "customizer.infra.ext.oss.endpoint=https://oss-cn-hangzhou.aliyuncs.com",
                        "customizer.infra.ext.oss.sts-endpoint=sts.cn-hangzhou.aliyuncs.com",
                        "customizer.infra.ext.oss.role-arn=acs:ram::123456:role/test",
                        "customizer.infra.ext.oss.buckets[0].bucket-name=demo-bucket",
                        "customizer.infra.ext.oss.buckets[0].bucket-endpoint=https://demo-bucket.oss-cn-hangzhou.aliyuncs.com",
                        "customizer.infra.ext.oss.buckets[0].primary=true"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OSS.class);
                    assertThat(context.getBean(OSS.class)).isSameAs(context.getBean("customOss"));
                    assertThat(context).hasSingleBean(IAcsClient.class);
                    assertThat(context.getBean(IAcsClient.class)).isSameAs(context.getBean("customAcsClient"));
                    assertThat(context).hasSingleBean(OssHelper.class);
                    assertThat(context.getBean(OssHelper.class)).isSameAs(context.getBean("customOssHelper"));
                    assertThat(context).hasSingleBean(AliYunSmsHelper.class);
                    assertThat(context.getBean(AliYunSmsHelper.class)).isSameAs(context.getBean("customSmsHelper"));
                    assertThat(context).hasSingleBean(SmsApi.class);
                    assertThat(context.getBean(SmsApi.class)).isSameAs(context.getBean("customSmsApi"));
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomExtBeansConfiguration {
        @Bean
        OSS customOss() {
            return mock(OSS.class);
        }

        @Bean
        IAcsClient customAcsClient() {
            return mock(IAcsClient.class);
        }

        @Bean
        OssHelper customOssHelper(IAcsClient customAcsClient, OSS customOss, OssProperties ossProperties) {
            return new OssHelper(customAcsClient, customOss, ossProperties);
        }

        @Bean
        AliYunSmsHelper customSmsHelper(AliYunSmsProperties properties) {
            return new AliYunSmsHelper(properties);
        }

        @Bean
        SmsApi customSmsApi() {
            return mock(SmsApi.class);
        }
    }
}
