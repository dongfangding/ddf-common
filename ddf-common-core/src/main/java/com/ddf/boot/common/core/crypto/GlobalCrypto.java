package com.ddf.boot.common.core.crypto;

import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.asymmetric.RSA;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.exception.SecureException;
import com.ddf.boot.common.core.util.SecureUtil;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.apache.commons.lang3.StringUtils;

/**
 * 全局加解密器（深模块）：基于注入的 {@link GlobalProperties} 执行 AES/RSA 加解密，
 * 内部按当前密钥值做键控缓存，天然支持 {@code @RefreshScope} 热刷新与纯内存单元测试。
 *
 * @author snowball
 * @version 1.0
 */
public class GlobalCrypto {

    private final GlobalProperties globalProperties;
    private final Object publicRsaLock = new Object();
    private final Object privateRsaLock = new Object();
    private volatile CachedSingleKeyRsa cachedPublicRsa;
    private volatile CachedSingleKeyRsa cachedPrivateRsa;

    public GlobalCrypto(GlobalProperties globalProperties) {
        this.globalProperties = Objects.requireNonNull(globalProperties, "globalProperties");
    }

    /**
     * 使用全局配置的 AES 密钥加密（CBC + 随机 IV）。
     */
    public String aesEncryptHex(String plainText) {
        return SecureUtil.aesEncryptHexWithKey(plainText, requireAesSecret());
    }

    /**
     * 使用全局配置的 AES 密钥解密（CBC + 前缀 IV）。
     */
    public String aesDecryptStr(String hexCipher) {
        return SecureUtil.aesDecryptStrWithKey(hexCipher, requireAesSecret());
    }

    /**
     * 使用全局配置的 RSA 私钥加密，输出十六进制密文。
     */
    public String rsaPrivateEncryptHex(String data) {
        return currentPrivateRsa().encryptHex(data, StandardCharsets.UTF_8, KeyType.PrivateKey);
    }

    /**
     * 使用全局配置的 RSA 私钥解密，密文可为十六进制或 Base64。
     */
    public String rsaPrivateDecryptStr(String data) {
        return currentPrivateRsa().decryptStr(data, KeyType.PrivateKey, StandardCharsets.UTF_8);
    }

    /**
     * 使用全局配置的 RSA 公钥加密，输出十六进制密文。
     */
    public String rsaPublicEncryptHex(String data) {
        return currentPublicRsa().encryptHex(data, StandardCharsets.UTF_8, KeyType.PublicKey);
    }

    /**
     * 使用全局配置的 RSA 公钥解密，密文可为十六进制或 Base64。
     */
    public String rsaPublicDecryptStr(String data) {
        return currentPublicRsa().decryptStr(data, KeyType.PublicKey, StandardCharsets.UTF_8);
    }

    /**
     * 使用全局配置的 RSA 私钥加密成 BCD(hex) 格式密文。
     */
    public String privateEncryptBcd(String data) {
        return currentPrivateRsa().encryptBcd(data, KeyType.PrivateKey, StandardCharsets.UTF_8);
    }

    /**
     * 使用全局配置的 RSA 私钥解密 BCD(hex) 格式密文。
     */
    public String privateDecryptFromBcd(String data) {
        return currentPrivateRsa().decryptStrFromBcd(data, KeyType.PrivateKey, StandardCharsets.UTF_8);
    }

    /**
     * 使用全局配置的 RSA 公钥加密成 BCD(hex) 格式密文。
     */
    public String publicEncryptBcd(String data) {
        return currentPublicRsa().encryptBcd(data, KeyType.PublicKey, StandardCharsets.UTF_8);
    }

    /**
     * 使用全局配置的 RSA 公钥解密 BCD(hex) 格式密文。
     */
    public String publicDecryptFromBcd(String data) {
        return currentPublicRsa().decryptStrFromBcd(data, KeyType.PublicKey, StandardCharsets.UTF_8);
    }

    private String requireAesSecret() {
        String secret = globalProperties.getAesSecret();
        if (StringUtils.isBlank(secret)) {
            throw new SecureException(
                    "AES secret 未配置，请通过 customizer.infra.global-properties.aes-secret 配置 AES 密钥");
        }
        return secret;
    }

    private RSA currentPublicRsa() {
        String publicKey = globalProperties.getRsaPublicKey();
        if (StringUtils.isBlank(publicKey)) {
            throw new SecureException("RSA 公钥未配置，请通过 GlobalProperties 配置 rsaPublicKey");
        }
        CachedSingleKeyRsa current = cachedPublicRsa;
        if (current != null && current.matches(publicKey)) {
            return current.rsa;
        }
        synchronized (publicRsaLock) {
            publicKey = globalProperties.getRsaPublicKey();
            if (StringUtils.isBlank(publicKey)) {
                throw new SecureException("RSA 公钥未配置，请通过 GlobalProperties 配置 rsaPublicKey");
            }
            current = cachedPublicRsa;
            if (current != null && current.matches(publicKey)) {
                return current.rsa;
            }
            RSA rebuilt = new RSA(null, publicKey);
            cachedPublicRsa = new CachedSingleKeyRsa(publicKey, rebuilt);
            return rebuilt;
        }
    }

    private RSA currentPrivateRsa() {
        String privateKey = globalProperties.getRsaPrivateKey();
        if (StringUtils.isBlank(privateKey)) {
            throw new SecureException("RSA 私钥未配置，请通过 GlobalProperties 配置 rsaPrivateKey");
        }
        CachedSingleKeyRsa current = cachedPrivateRsa;
        if (current != null && current.matches(privateKey)) {
            return current.rsa;
        }
        synchronized (privateRsaLock) {
            privateKey = globalProperties.getRsaPrivateKey();
            if (StringUtils.isBlank(privateKey)) {
                throw new SecureException("RSA 私钥未配置，请通过 GlobalProperties 配置 rsaPrivateKey");
            }
            current = cachedPrivateRsa;
            if (current != null && current.matches(privateKey)) {
                return current.rsa;
            }
            RSA rebuilt = new RSA(privateKey, null);
            cachedPrivateRsa = new CachedSingleKeyRsa(privateKey, rebuilt);
            return rebuilt;
        }
    }

    private static final class CachedSingleKeyRsa {
        private final String key;
        private final RSA rsa;

        private CachedSingleKeyRsa(String key, RSA rsa) {
            this.key = key;
            this.rsa = rsa;
        }

        private boolean matches(String key) {
            return Objects.equals(this.key, key);
        }
    }
}
