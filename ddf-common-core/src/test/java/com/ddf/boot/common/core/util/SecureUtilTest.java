package com.ddf.boot.common.core.util;

import cn.hutool.crypto.asymmetric.RSA;
import com.ddf.boot.common.core.exception.SecureException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SecureUtil} 无状态密码学原语纯内存测试（零 Spring 容器、零顺序依赖）。
 */
class SecureUtilTest {

    private static final String DATA = "snowball";
    private static final String AES_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    @DisplayName("AES-CBC 带随机 IV 加解密往返，且相同明文每次密文不同")
    void aesEncryptAndDecryptWithKey() {
        String cipher1 = SecureUtil.aesEncryptHexWithKey(DATA, AES_SECRET);
        String cipher2 = SecureUtil.aesEncryptHexWithKey(DATA, AES_SECRET);

        assertThat(cipher1).isNotEqualTo(cipher2);
        assertThat(SecureUtil.aesDecryptStrWithKey(cipher1, AES_SECRET)).isEqualTo(DATA);
        assertThat(SecureUtil.aesDecryptStrWithKey(cipher2, AES_SECRET)).isEqualTo(DATA);
    }

    @Test
    @DisplayName("RSA Hex 与 BCD 加解密往返")
    void rsaAndBcdRoundTripsWithExplicitKeys() {
        RSA rsa = new RSA();
        String privateKey = rsa.getPrivateKeyBase64();
        String publicKey = rsa.getPublicKeyBase64();

        assertThat(SecureUtil.rsaPublicDecryptStr(SecureUtil.rsaPrivateEncryptHex(DATA, privateKey), publicKey))
                .isEqualTo(DATA);
        assertThat(SecureUtil.rsaPrivateDecryptStr(SecureUtil.rsaPublicEncryptHex(DATA, publicKey), privateKey))
                .isEqualTo(DATA);
        assertThat(SecureUtil.publicDecryptFromBcd(SecureUtil.privateEncryptBcd(DATA, privateKey), publicKey))
                .isEqualTo(DATA);
        assertThat(SecureUtil.privateDecryptFromBcd(SecureUtil.publicEncryptBcd(DATA, publicKey), privateKey))
                .isEqualTo(DATA);
    }

    @Test
    @DisplayName("缺失密钥或非法空密文时应抛出 SecureException")
    void blankKeyShouldThrowSecureException() {
        assertThatThrownBy(() -> SecureUtil.aesEncryptHexWithKey(DATA, ""))
                .isInstanceOf(SecureException.class);
        assertThatThrownBy(() -> SecureUtil.aesDecryptStrWithKey("", AES_SECRET))
                .isInstanceOf(SecureException.class);
        assertThatThrownBy(() -> SecureUtil.aesDecryptStrWithKey(null, AES_SECRET))
                .isInstanceOf(SecureException.class);
        assertThatThrownBy(() -> SecureUtil.rsaPrivateEncryptHex(DATA, null))
                .isInstanceOf(SecureException.class);
        assertThatThrownBy(() -> SecureUtil.rsaPublicEncryptHex(DATA, " "))
                .isInstanceOf(SecureException.class);
        assertThatThrownBy(() -> SecureUtil.signWithHMac(DATA, null))
                .isInstanceOf(SecureException.class);
        assertThatThrownBy(() -> SecureUtil.signWithHMac(DATA, "  "))
                .isInstanceOf(SecureException.class);
    }

    @Test
    @DisplayName("HMAC / BCrypt / MD5 无状态原语测试")
    void hashAndMacPrimitives() {
        assertThat(SecureUtil.signWithHMac(DATA, "k1")).isEqualTo(SecureUtil.signWithHMac(DATA, "k1"));
        assertThat(SecureUtil.signWithHMac(DATA, "k1")).isNotEqualTo(SecureUtil.signWithHMac(DATA, "k2"));

        String encoded = SecureUtil.bCryptEncoder("pwd-123");
        assertThat(SecureUtil.bCryptMatch("pwd-123", encoded)).isTrue();
        assertThat(SecureUtil.bCryptMatch("wrong", encoded)).isFalse();

        assertThat(SecureUtil.md5Hex(DATA)).hasSize(32);
    }
}
