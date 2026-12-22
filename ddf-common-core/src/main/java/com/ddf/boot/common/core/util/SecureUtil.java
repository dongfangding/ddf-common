package com.ddf.boot.common.core.util;

import cn.hutool.core.util.HexUtil;
import cn.hutool.crypto.Mode;
import cn.hutool.crypto.Padding;
import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.asymmetric.RSA;
import cn.hutool.crypto.digest.HMac;
import cn.hutool.crypto.digest.HmacAlgorithm;
import cn.hutool.crypto.symmetric.AES;
import com.ddf.boot.common.core.encode.BCryptPasswordEncoder;
import com.ddf.boot.common.core.exception.SecureException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;

/**
 * 纯无状态密码学原语工具类（零 Spring 容器依赖、零全局配置静态缓存）。
 * <p>
 * 所有对称/非对称加解密方法均显式接收密钥参数；若需读取全局配置 {@code GlobalProperties} 并感知
 * {@code @RefreshScope} 密钥热刷新，请注入 {@link com.ddf.boot.common.core.crypto.GlobalCrypto}。
 * </p>
 *
 * @author dongfang.ding on 2018/5/31
 * @since 2022/5/24 22:57
 **/
public final class SecureUtil {

    private static final Charset UTF_8 = StandardCharsets.UTF_8;

    /**
     * AES IV 长度（字节），AES 块大小固定为 16 字节
     */
    private static final int AES_IV_LENGTH = 16;

    /**
     * 用于生成随机 IV 的安全随机源
     */
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * 密码随机散列工具类
     */
    private static final BCryptPasswordEncoder B_CRYPT_PASSWORD_ENCODER = new BCryptPasswordEncoder();

    private SecureUtil() {
    }

    /**
     * 使用指定私钥进行 RSA 私钥加密，输出十六进制密文。
     */
    public static String rsaPrivateEncryptHex(String data, String privateKey) {
        return createPrivateRsa(privateKey).encryptHex(data, UTF_8, KeyType.PrivateKey);
    }

    /**
     * 使用指定私钥进行 RSA 私钥解密，密文可为十六进制或 Base64。
     */
    public static String rsaPrivateDecryptStr(String data, String privateKey) {
        return createPrivateRsa(privateKey).decryptStr(data, KeyType.PrivateKey, UTF_8);
    }

    /**
     * 使用指定公钥进行 RSA 公钥加密，输出十六进制密文。
     */
    public static String rsaPublicEncryptHex(String data, String publicKey) {
        return createPublicRsa(publicKey).encryptHex(data, UTF_8, KeyType.PublicKey);
    }

    /**
     * 使用指定公钥进行 RSA 公钥解密，密文可为十六进制或 Base64。
     */
    public static String rsaPublicDecryptStr(String data, String publicKey) {
        return createPublicRsa(publicKey).decryptStr(data, KeyType.PublicKey, UTF_8);
    }

    /**
     * 使用指定私钥进行 RSA 私钥加密成 BCD(hex) 格式密文。
     */
    public static String privateEncryptBcd(String data, String privateKey) {
        return createPrivateRsa(privateKey).encryptBcd(data, KeyType.PrivateKey, UTF_8);
    }

    /**
     * 使用指定私钥解密 BCD(hex) 格式密文。
     */
    public static String privateDecryptFromBcd(String data, String privateKey) {
        return createPrivateRsa(privateKey).decryptStrFromBcd(data, KeyType.PrivateKey, UTF_8);
    }

    /**
     * 使用指定公钥进行 RSA 公钥加密成 BCD(hex) 格式密文。
     */
    public static String publicEncryptBcd(String data, String publicKey) {
        return createPublicRsa(publicKey).encryptBcd(data, KeyType.PublicKey, UTF_8);
    }

    /**
     * 使用指定公钥解密 BCD(hex) 格式密文。
     */
    public static String publicDecryptFromBcd(String data, String publicKey) {
        return createPublicRsa(publicKey).decryptStrFromBcd(data, KeyType.PublicKey, UTF_8);
    }

    /**
     * 生成 HMAC-SHA256 十六进制摘要。
     */
    public static String signWithHMac(String data, String key) {
        if (StringUtils.isBlank(key)) {
            throw new SecureException("HMAC key 不能为空");
        }
        HMac mac = new HMac(HmacAlgorithm.HmacSHA256, key.getBytes(UTF_8));
        return mac.digestHex(data);
    }

    /**
     * 使用指定秘钥的 AES 加密成十六进制（CBC 模式 + 随机 IV，IV 前缀进密文）。
     */
    public static String aesEncryptHexWithKey(String str, String secret) {
        if (StringUtils.isBlank(secret)) {
            throw new SecureException("AES secret 不能为空");
        }
        return aesCbcEncryptHex(secret.getBytes(UTF_8), str);
    }

    /**
     * 使用指定秘钥的 AES 解密十六进制数据（CBC 模式，从密文中分离前缀 IV）。
     */
    public static String aesDecryptStrWithKey(String str, String secret) {
        if (StringUtils.isBlank(secret)) {
            throw new SecureException("AES secret 不能为空");
        }
        return aesCbcDecryptStr(secret.getBytes(UTF_8), str);
    }

    private static RSA createPrivateRsa(String privateKey) {
        if (StringUtils.isBlank(privateKey)) {
            throw new SecureException("RSA 私钥不能为空");
        }
        return new RSA(privateKey, null);
    }

    private static RSA createPublicRsa(String publicKey) {
        if (StringUtils.isBlank(publicKey)) {
            throw new SecureException("RSA 公钥不能为空");
        }
        return new RSA(null, publicKey);
    }

    /**
     * AES-CBC 加密，随机 IV 前缀进密文，避免 ECB 模式的可预测性。
     */
    private static String aesCbcEncryptHex(byte[] key, String str) {
        byte[] iv = new byte[AES_IV_LENGTH];
        SECURE_RANDOM.nextBytes(iv);
        AES aes = new AES(Mode.CBC, Padding.PKCS5Padding, key, iv);
        byte[] cipher = aes.encrypt(str, UTF_8);
        return HexUtil.encodeHexStr(iv) + HexUtil.encodeHexStr(cipher);
    }

    /**
     * AES-CBC 解密，从 hex 密文中分离前缀 IV。
     */
    private static String aesCbcDecryptStr(byte[] key, String str) {
        byte[] data = HexUtil.decodeHex(str);
        if (data == null || data.length <= AES_IV_LENGTH) {
            throw new SecureException("AES 密文非法");
        }
        byte[] iv = Arrays.copyOfRange(data, 0, AES_IV_LENGTH);
        byte[] cipher = Arrays.copyOfRange(data, AES_IV_LENGTH, data.length);
        AES aes = new AES(Mode.CBC, Padding.PKCS5Padding, key, iv);
        return aes.decryptStr(cipher, UTF_8);
    }

    /**
     * 随机散列函数摘要（BCrypt）。
     */
    public static String bCryptEncoder(String originStr) {
        return B_CRYPT_PASSWORD_ENCODER.encode(originStr);
    }

    /**
     * 验证随机散列函数摘要是否匹配（BCrypt）。
     */
    public static boolean bCryptMatch(String originStr, String encodeStr) {
        return B_CRYPT_PASSWORD_ENCODER.matches(originStr, encodeStr);
    }

    /**
     * Calculates the MD5 digest and returns the value as a 32 character hex string.
     */
    public static String md5Hex(final String data) {
        return DigestUtils.md5Hex(data);
    }
}
