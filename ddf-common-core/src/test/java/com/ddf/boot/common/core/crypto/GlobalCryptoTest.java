package com.ddf.boot.common.core.crypto;

import cn.hutool.crypto.asymmetric.RSA;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.exception.SecureException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link GlobalCrypto} 深模块纯内存测试：配置驱动加解密、缺省校验与 @RefreshScope 动态密钥热刷新。
 */
class GlobalCryptoTest {

    private static final String DATA = "snowball-payload";

    @Test
    @DisplayName("AES 加解密随 GlobalProperties 动态更新立即生效")
    void aesShouldRespectDynamicKeyRefresh() {
        GlobalProperties props = new GlobalProperties();
        props.setAesSecret("0123456789abcdef0123456789abcdef");
        GlobalCrypto crypto = new GlobalCrypto(props);

        String cipherV1 = crypto.aesEncryptHex(DATA);
        assertThat(crypto.aesDecryptStr(cipherV1)).isEqualTo(DATA);

        // 动态刷新密钥
        props.setAesSecret("abcdef0123456789abcdef0123456789");
        String cipherV2 = crypto.aesEncryptHex(DATA);
        assertThat(crypto.aesDecryptStr(cipherV2)).isEqualTo(DATA);
        assertThatThrownBy(() -> crypto.aesDecryptStr(cipherV1)).isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("RSA Hex 与 BCD 往返，且密钥对热刷新后自动重建缓存")
    void rsaShouldRebuildCacheWhenKeyPairChanges() {
        RSA pair1 = new RSA();
        RSA pair2 = new RSA();
        GlobalProperties props = new GlobalProperties();
        props.setRsaPrivateKey(pair1.getPrivateKeyBase64());
        props.setRsaPublicKey(pair1.getPublicKeyBase64());
        GlobalCrypto crypto = new GlobalCrypto(props);

        String bcd1 = crypto.privateEncryptBcd(DATA);
        assertThat(crypto.publicDecryptFromBcd(bcd1)).isEqualTo(DATA);
        String hex1 = crypto.rsaPublicEncryptHex(DATA);
        assertThat(crypto.rsaPrivateDecryptStr(hex1)).isEqualTo(DATA);

        // 切换为第二套 RSA 密钥对
        props.setRsaPrivateKey(pair2.getPrivateKeyBase64());
        props.setRsaPublicKey(pair2.getPublicKeyBase64());
        String bcd2 = crypto.publicEncryptBcd(DATA);
        assertThat(crypto.privateDecryptFromBcd(bcd2)).isEqualTo(DATA);
        assertThatThrownBy(() -> crypto.publicDecryptFromBcd(bcd1)).isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("未配置密钥时延迟抛出明确 SecureException，且构造期不提前访问配置")
    void missingKeysShouldFailLazilyWithClearMessage() {
        GlobalProperties empty = new GlobalProperties();
        GlobalCrypto crypto = new GlobalCrypto(empty);

        assertThatThrownBy(() -> crypto.aesEncryptHex(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("AES secret");
        assertThatThrownBy(() -> crypto.rsaPrivateEncryptHex(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA");
    }

    @Test
    @DisplayName("RSA DCL 锁内应各自重新读取对应公钥或私钥，确保并发热刷新时使用最新密钥重建缓存")
    void rsaShouldRereadKeyPairInsideSynchronizedBlock() {
        RSA pair1 = new RSA();
        RSA pair2 = new RSA();
        AtomicInteger privateReads = new AtomicInteger();
        AtomicInteger publicReads = new AtomicInteger();
        GlobalProperties props = new GlobalProperties() {
            @Override
            public String getRsaPrivateKey() {
                // 第 1 次为锁外读取返回 pair1，第 2 次起（锁内重读及后续调用）返回 pair2
                return privateReads.incrementAndGet() == 1 ? pair1.getPrivateKeyBase64() : pair2.getPrivateKeyBase64();
            }

            @Override
            public String getRsaPublicKey() {
                return publicReads.incrementAndGet() == 1 ? pair1.getPublicKeyBase64() : pair2.getPublicKeyBase64();
            }
        };

        GlobalCrypto crypto = new GlobalCrypto(props);
        String publicHex = crypto.rsaPublicEncryptHex(DATA);
        // 仅公钥操作不应读取私钥；若锁内未重读则会用 pair1 加密，导致 pair2 无法解密
        assertThat(pair2.decryptStr(publicHex, cn.hutool.crypto.asymmetric.KeyType.PrivateKey)).isEqualTo(DATA);
        assertThat(publicReads.get()).isGreaterThanOrEqualTo(2);
        assertThat(privateReads.get()).isZero();

        String privateHex = crypto.rsaPrivateEncryptHex(DATA);
        assertThat(pair2.decryptStr(privateHex, cn.hutool.crypto.asymmetric.KeyType.PublicKey)).isEqualTo(DATA);
        assertThat(privateReads.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("RSA DCL 锁内重读到密钥已被清空时应抛出 SecureException")
    void rsaShouldThrowWhenKeyPairBecomesBlankInsideSynchronizedBlock() {
        RSA pair1 = new RSA();
        AtomicInteger privateReads = new AtomicInteger();
        AtomicInteger publicReads = new AtomicInteger();
        GlobalProperties props = new GlobalProperties() {
            @Override
            public String getRsaPrivateKey() {
                return privateReads.incrementAndGet() == 1 ? pair1.getPrivateKeyBase64() : "";
            }

            @Override
            public String getRsaPublicKey() {
                return publicReads.incrementAndGet() == 1 ? pair1.getPublicKeyBase64() : "";
            }
        };

        GlobalCrypto crypto = new GlobalCrypto(props);
        assertThatThrownBy(() -> crypto.rsaPublicEncryptHex(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 公钥");
        assertThatThrownBy(() -> crypto.rsaPrivateEncryptHex(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 私钥");
    }

    @Test
    @DisplayName("仅配置 RSA 公钥时，公钥加解密应正常工作，私钥操作应抛出 SecureException")
    void rsaPublicOnlyShouldWorkWithoutPrivateKey() {
        RSA pair = new RSA();
        GlobalProperties props = new GlobalProperties();
        props.setRsaPublicKey(pair.getPublicKeyBase64());
        GlobalCrypto crypto = new GlobalCrypto(props);

        String publicEncryptedHex = crypto.rsaPublicEncryptHex(DATA);
        assertThat(pair.decryptStr(publicEncryptedHex, cn.hutool.crypto.asymmetric.KeyType.PrivateKey))
                .isEqualTo(DATA);

        String publicEncryptedBcd = crypto.publicEncryptBcd(DATA);
        assertThat(pair.decryptStrFromBcd(publicEncryptedBcd, cn.hutool.crypto.asymmetric.KeyType.PrivateKey))
                .isEqualTo(DATA);

        String privateEncryptedHex = pair.encryptHex(DATA, cn.hutool.crypto.asymmetric.KeyType.PrivateKey);
        assertThat(crypto.rsaPublicDecryptStr(privateEncryptedHex)).isEqualTo(DATA);

        String privateEncryptedBcd = pair.encryptBcd(DATA, cn.hutool.crypto.asymmetric.KeyType.PrivateKey);
        assertThat(crypto.publicDecryptFromBcd(privateEncryptedBcd)).isEqualTo(DATA);

        assertThatThrownBy(() -> crypto.rsaPrivateEncryptHex(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 私钥");
        assertThatThrownBy(() -> crypto.rsaPrivateDecryptStr(publicEncryptedHex))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 私钥");
        assertThatThrownBy(() -> crypto.privateEncryptBcd(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 私钥");
        assertThatThrownBy(() -> crypto.privateDecryptFromBcd(publicEncryptedBcd))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 私钥");
    }

    @Test
    @DisplayName("仅配置 RSA 私钥时，私钥加解密应正常工作，公钥操作应抛出 SecureException")
    void rsaPrivateOnlyShouldWorkWithoutPublicKey() {
        RSA pair = new RSA();
        GlobalProperties props = new GlobalProperties();
        props.setRsaPrivateKey(pair.getPrivateKeyBase64());
        GlobalCrypto crypto = new GlobalCrypto(props);

        String privateEncryptedHex = crypto.rsaPrivateEncryptHex(DATA);
        assertThat(pair.decryptStr(privateEncryptedHex, cn.hutool.crypto.asymmetric.KeyType.PublicKey))
                .isEqualTo(DATA);

        String privateEncryptedBcd = crypto.privateEncryptBcd(DATA);
        assertThat(pair.decryptStrFromBcd(privateEncryptedBcd, cn.hutool.crypto.asymmetric.KeyType.PublicKey))
                .isEqualTo(DATA);

        String publicEncryptedHex = pair.encryptHex(DATA, cn.hutool.crypto.asymmetric.KeyType.PublicKey);
        assertThat(crypto.rsaPrivateDecryptStr(publicEncryptedHex)).isEqualTo(DATA);

        String publicEncryptedBcd = pair.encryptBcd(DATA, cn.hutool.crypto.asymmetric.KeyType.PublicKey);
        assertThat(crypto.privateDecryptFromBcd(publicEncryptedBcd)).isEqualTo(DATA);

        assertThatThrownBy(() -> crypto.rsaPublicEncryptHex(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 公钥");
        assertThatThrownBy(() -> crypto.rsaPublicDecryptStr(privateEncryptedHex))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 公钥");
        assertThatThrownBy(() -> crypto.publicEncryptBcd(DATA))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 公钥");
        assertThatThrownBy(() -> crypto.publicDecryptFromBcd(privateEncryptedBcd))
                .isInstanceOf(SecureException.class)
                .hasMessageContaining("RSA 公钥");
    }
}
