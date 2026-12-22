package com.ddf.boot.common.ext.sms.aliyun.config;

import com.ddf.boot.common.core.crypto.GlobalCrypto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AliYunSmsProperties} 密钥原子解密、幂等性、防外部绑定与脱敏测试。
 */
class AliYunSmsPropertiesTest {

    @Test
    @DisplayName("第二个密钥解密抛异常时应保持原子性：不部分覆盖 accessKeyId 且支持后续重试成功")
    void shouldRemainAtomicWhenSecondDecryptFailsAndAllowRetry() {
        AliYunSmsProperties props = new AliYunSmsProperties();
        props.setEnable(true);
        props.setSecretAccessKey(true);
        props.setAccessKeyId("enc-sms-ak");
        props.setAccessKeySecret("enc-sms-sk");

        GlobalCrypto failingCrypto = mock(GlobalCrypto.class);
        when(failingCrypto.aesDecryptStr("enc-sms-ak")).thenReturn("plain-sms-ak");
        when(failingCrypto.aesDecryptStr("enc-sms-sk")).thenThrow(new IllegalStateException("decrypt sms sk failed"));

        assertThatThrownBy(() -> props.decryptSecretsIfNeeded(failingCrypto))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("decrypt sms sk failed");

        assertThat(props.getAccessKeyId()).isEqualTo("enc-sms-ak");
        assertThat(props.getAccessKeySecret()).isEqualTo("enc-sms-sk");

        GlobalCrypto healthyCrypto = mock(GlobalCrypto.class);
        when(healthyCrypto.aesDecryptStr("enc-sms-ak")).thenReturn("plain-sms-ak");
        when(healthyCrypto.aesDecryptStr("enc-sms-sk")).thenReturn("plain-sms-sk");

        props.decryptSecretsIfNeeded(healthyCrypto);
        assertThat(props.getAccessKeyId()).isEqualTo("plain-sms-ak");
        assertThat(props.getAccessKeySecret()).isEqualTo("plain-sms-sk");

        props.decryptSecretsIfNeeded(healthyCrypto);
        verify(healthyCrypto, times(1)).aesDecryptStr("enc-sms-ak");
        verify(healthyCrypto, times(1)).aesDecryptStr("enc-sms-sk");
    }

    @Test
    @DisplayName("不得暴露 setDecrypted/isDecrypted 防止配置属性外部绑定绕过，且 toString 不应泄露密钥")
    void shouldHideDecryptedFromLombokAndExcludeSecretsFromToString() {
        assertThatThrownBy(() -> AliYunSmsProperties.class.getMethod("setDecrypted", boolean.class))
                .isInstanceOf(NoSuchMethodException.class);
        assertThatThrownBy(() -> AliYunSmsProperties.class.getMethod("isDecrypted"))
                .isInstanceOf(NoSuchMethodException.class);

        AliYunSmsProperties props = new AliYunSmsProperties();
        props.setEndpoint("dysmsapi.aliyuncs.com");
        props.setAccessKeyId("SMS_SECRET_AK");
        props.setAccessKeySecret("SMS_SECRET_SK");

        String str = props.toString();
        assertThat(str).contains("dysmsapi.aliyuncs.com");
        assertThat(str).doesNotContain("SMS_SECRET_AK");
        assertThat(str).doesNotContain("SMS_SECRET_SK");
        assertThat(str).doesNotContain("decrypted");
    }

    @Test
    @DisplayName("未启用或未开启加密时应跳过；开启加密但缺少 GlobalCrypto 时应快速失败")
    void shouldSkipWhenDisabledAndFailWhenCryptoMissing() {
        AliYunSmsProperties disabled = new AliYunSmsProperties();
        disabled.setEnable(false);
        disabled.setSecretAccessKey(true);
        disabled.setAccessKeyId("enc-ak");
        disabled.setAccessKeySecret("enc-sk");
        disabled.decryptSecretsIfNeeded(null);
        assertThat(disabled.getAccessKeyId()).isEqualTo("enc-ak");

        AliYunSmsProperties encrypted = new AliYunSmsProperties();
        encrypted.setEnable(true);
        encrypted.setSecretAccessKey(true);
        encrypted.setAccessKeyId("enc-ak");
        encrypted.setAccessKeySecret("enc-sk");
        assertThatThrownBy(() -> encrypted.decryptSecretsIfNeeded(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("GlobalCrypto");
    }
}
