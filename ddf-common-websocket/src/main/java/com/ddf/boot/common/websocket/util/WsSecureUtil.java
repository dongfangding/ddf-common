package com.ddf.boot.common.websocket.util;

import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.asymmetric.RSA;
import cn.hutool.crypto.digest.HMac;
import cn.hutool.crypto.digest.HmacAlgorithm;
import com.ddf.boot.common.core.helper.SpringContextHolder;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 提供一个默认的基于RSA的工具类。
 * <p>
 * <b>密钥来源</b>：本类使用 websocket 模块自身的配置（rsaPrivateKey/rsaPublicKey）；
 * core 模块的 {@code SecureUtil} 使用 global-properties 中的密钥，密钥来源不同，
 * 两者的密文不可互相解密。本类与 SecureUtil 中形似的方法是刻意并存的两份实现，
 * 不要为了"去重"改成互相委托 —— 那会静默改变加密所用密钥，导致既有对端解密失败。
 *
 * @author dongfang.ding
 */
public class WsSecureUtil {

    private static final Charset UTF_8 = StandardCharsets.UTF_8;

    private static volatile RSA RSA;

    /**
     * 懒加载 RSA，密钥必须由接入方配置，禁止内置默认密钥
     */
    private static RSA getRsa() {
        if (RSA == null) {
            synchronized (WsSecureUtil.class) {
                if (RSA == null) {
                    final WebSocketProperties properties = SpringContextHolder.getBeanWithStatic(
                            WebSocketProperties.class);
                    if (properties != null && properties.getRsaPrivateKey() != null) {
                        RSA = new RSA(properties.getRsaPrivateKey(), properties.getRsaPublicKey());
                    } else {
                        throw new IllegalStateException("WebSocket RSA 密钥未配置，必须配置 rsaPrivateKey/rsaPublicKey");
                    }
                }
            }
        }
        return RSA;
    }

    /**
     * 测试场景注入 RSA 实例
     */
    static void setRsaForTest(RSA rsa) {
        RSA = rsa;
    }

    /**
     * 私钥加密
     *
     * @param data 待处理数据
     * @return java.lang.String
     * @since 2019/11/29 12:02
     **/
    public static String privateEncryptBcd(String data) {
        return getRsa().encryptBcd(data, KeyType.PrivateKey, UTF_8);
    }


    /**
     * 私钥解密
     *
     * @param data 待处理数据
     * @return java.lang.String
     * @since 2019/11/29 0029 12:03
     **/
    public static String privateDecryptFromBcd(String data) {
        return getRsa().decryptStrFromBcd(data, KeyType.PrivateKey, UTF_8);
    }



    /**
     * 公钥加密
     *
     * @param data 待处理数据
     * @return java.lang.String
     * @since 2019/11/29 12:02
     **/
    public static String publicEncryptBcd(String data) {
        return getRsa().encryptBcd(data, KeyType.PublicKey, UTF_8);
    }


    /**
     * 公钥解密
     *
     * @param data 待处理数据
     * @return java.lang.String
     * @since 2019/11/29 12:03
     **/
    public static String publicDecryptFromBcd(String data) {
        return getRsa().decryptStrFromBcd(data, KeyType.PublicKey, UTF_8);
    }

    /**
     * 生成摘要
     *
     * @param data 待处理数据
     * @param key 目标键
     * @return java.lang.String
     * @since 2019/11/29 12:06
     **/
    public static String signWithHMac(String data, String key) {
        HMac mac = new HMac(HmacAlgorithm.HmacSHA256, key.getBytes(UTF_8));
        return mac.digestHex(data);
    }
}
