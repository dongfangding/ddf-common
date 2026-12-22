package com.ddf.boot.common.ext.oss.config;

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
 * {@link OssProperties} 密钥原子解密、幂等性、防外部绑定与脱敏测试。
 */
class OssPropertiesTest {

    @Test
    @DisplayName("第二个密钥解密抛异常时应保持原子性：不部分覆盖 accessKeyId 且支持后续重试成功")
    void shouldRemainAtomicWhenSecondDecryptFailsAndAllowRetry() {
        OssProperties props = new OssProperties();
        props.setEnable(true);
        props.setSecret(true);
        props.setAccessKeyId("enc-ak");
        props.setAccessKeySecret("enc-sk");

        GlobalCrypto failingCrypto = mock(GlobalCrypto.class);
        when(failingCrypto.aesDecryptStr("enc-ak")).thenReturn("plain-ak");
        when(failingCrypto.aesDecryptStr("enc-sk")).thenThrow(new IllegalStateException("decrypt sk failed"));

        assertThatThrownBy(() -> props.decryptSecretsIfNeeded(failingCrypto))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("decrypt sk failed");

        // 原子性保障：accessKeyId 未被提前覆盖为明文，且可安全重试
        assertThat(props.getAccessKeyId()).isEqualTo("enc-ak");
        assertThat(props.getAccessKeySecret()).isEqualTo("enc-sk");

        GlobalCrypto healthyCrypto = mock(GlobalCrypto.class);
        when(healthyCrypto.aesDecryptStr("enc-ak")).thenReturn("plain-ak");
        when(healthyCrypto.aesDecryptStr("enc-sk")).thenReturn("plain-sk");

        props.decryptSecretsIfNeeded(healthyCrypto);
        assertThat(props.getAccessKeyId()).isEqualTo("plain-ak");
        assertThat(props.getAccessKeySecret()).isEqualTo("plain-sk");

        // 幂等性保障：再次调用不会重复解密
        props.decryptSecretsIfNeeded(healthyCrypto);
        verify(healthyCrypto, times(1)).aesDecryptStr("enc-ak");
        verify(healthyCrypto, times(1)).aesDecryptStr("enc-sk");
    }

    @Test
    @DisplayName("不得暴露 setDecrypted/isDecrypted 防止配置属性外部绑定绕过，且 toString 不应泄露密钥")
    void shouldHideDecryptedFromLombokAndExcludeSecretsFromToString() {
        assertThatThrownBy(() -> OssProperties.class.getMethod("setDecrypted", boolean.class))
                .isInstanceOf(NoSuchMethodException.class);
        assertThatThrownBy(() -> OssProperties.class.getMethod("isDecrypted"))
                .isInstanceOf(NoSuchMethodException.class);

        OssProperties props = new OssProperties();
        props.setEndpoint("https://oss-cn-hangzhou.aliyuncs.com");
        props.setAccessKeyId("SECRET_AK_VALUE");
        props.setAccessKeySecret("SECRET_SK_VALUE");

        String str = props.toString();
        assertThat(str).contains("oss-cn-hangzhou.aliyuncs.com");
        assertThat(str).doesNotContain("SECRET_AK_VALUE");
        assertThat(str).doesNotContain("SECRET_SK_VALUE");
        assertThat(str).doesNotContain("decrypted");
    }

    @Test
    @DisplayName("未启用或未开启加密时应直接跳过；开启加密但缺少 GlobalCrypto 时应快速失败")
    void shouldSkipWhenDisabledAndFailWhenCryptoMissing() {
        OssProperties disabled = new OssProperties();
        disabled.setEnable(false);
        disabled.setSecret(true);
        disabled.setAccessKeyId("enc-ak");
        disabled.setAccessKeySecret("enc-sk");
        disabled.decryptSecretsIfNeeded(null);
        assertThat(disabled.getAccessKeyId()).isEqualTo("enc-ak");

        OssProperties encrypted = new OssProperties();
        encrypted.setEnable(true);
        encrypted.setSecret(true);
        encrypted.setAccessKeyId("enc-ak");
        encrypted.setAccessKeySecret("enc-sk");
        assertThatThrownBy(() -> encrypted.decryptSecretsIfNeeded(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("GlobalCrypto");
    }
}
