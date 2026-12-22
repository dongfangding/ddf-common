package com.ddf.boot.common.websocket.interceptor;

import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.asymmetric.RSA;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import com.ddf.boot.common.websocket.util.WsSecureUtil;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

/**
 * 基于 WebSocket 模块自身 RSA 密钥对的对称加解密与验签处理器
 * <p>
 * 出站（{@link #encryptMessage}）与入站（{@link #decryptMessage}、{@link #decryptHandshakeToken}）
 * 统一使用 {@link WebSocketProperties} 配置的 RSA 密钥对，彻底消除原先入站误用 {@code GlobalCrypto}
 * 导致的密钥来源不一致问题。
 *
 * @author dongfang.ding
 * @since 2020/9/16 0016 22:43
 */
@Slf4j
public class RSAEncryptProcessor implements EncryptProcessor {

    private record CachedRsa(String fingerprint, RSA rsa) {
    }

    private final WebSocketProperties webSocketProperties;
    private volatile CachedRsa cachedRsa;

    public RSAEncryptProcessor(WebSocketProperties webSocketProperties) {
        this.webSocketProperties = Objects.requireNonNull(webSocketProperties, "webSocketProperties must not be null");
    }

    /**
     * 解密握手时需要的 token 参数（客户端用服务端公钥加密，服务端用私钥解密）
     */
    @Override
    public String decryptHandshakeToken(String token) {
        return getRsa().decryptStrFromBcd(token, KeyType.PrivateKey, StandardCharsets.UTF_8);
    }

    /**
     * 加密要发送的消息对象（附带 HMAC 签名后使用服务端私钥加密）
     */
    @Override
    public <T> String encryptMessage(Message<T> message) {
        Message<T> signed = Message.wrapperWithSign(message);
        return getRsa().encryptBcd(JsonUtil.asString(signed), KeyType.PrivateKey, StandardCharsets.UTF_8);
    }

    /**
     * 解密并验签入站消息（客户端使用服务端公钥加密并附带 HMAC 签名，服务端使用私钥解密并验签）。
     * <p>
     * 安全边界说明：为保持既有客户端协议兼容，当前验签以报文中的明文 {@code cmd} 作为 HMAC 密钥且仅覆盖
     * {@code body} 字段，该机制属于历史协议完整性校验，不等同于抗伪造身份认证；身份鉴别应依赖握手鉴权与会话绑定。
     */
    @Override
    public Message<?> decryptMessage(String payload) {
        log.debug("待解密数据长度: {}", payload == null ? 0 : payload.length());
        if (StringUtils.isBlank(payload)) {
            return null;
        }
        String decrypt = getRsa().decryptStrFromBcd(payload, KeyType.PrivateKey, StandardCharsets.UTF_8);
        log.debug("解密后数据长度: {}", decrypt == null ? 0 : decrypt.length());
        Message<?> message = JsonUtil.toBean(decrypt, Message.class);
        if (message == null) {
            return null;
        }
        Map<String, String> extraMap = message.getExtraMap();
        String signStr = extraMap == null ? null : extraMap.get("sign");
        if (StringUtils.isAnyBlank(signStr, message.getCmd())) {
            log.warn("验签失败：签名或指令为空，requestId={}, cmd={}", message.getRequestId(), message.getCmd());
            return null;
        }
        String dataSign = WsSecureUtil.signWithHMac(JsonUtil.asString(message.getBody()), message.getCmd());
        if (StringUtils.isBlank(dataSign) || !MessageDigest.isEqual(
                dataSign.getBytes(StandardCharsets.UTF_8), signStr.getBytes(StandardCharsets.UTF_8))) {
            log.error("验签不通过！！requestId={}, cmd={}", message.getRequestId(), message.getCmd());
            return null;
        }
        log.debug("验签通过，requestId={}, cmd={}", message.getRequestId(), message.getCmd());
        return message;
    }

    private RSA getRsa() {
        String privateKey = webSocketProperties.getRsaPrivateKey();
        String publicKey = webSocketProperties.getRsaPublicKey();
        if (StringUtils.isBlank(privateKey)) {
            throw new IllegalStateException("WebSocket RSA 密钥未配置，必须配置 rsaPrivateKey/rsaPublicKey");
        }
        String fingerprint = buildFingerprint(privateKey, publicKey);
        CachedRsa current = cachedRsa;
        if (current != null && fingerprint.equals(current.fingerprint())) {
            return current.rsa();
        }
        synchronized (this) {
            String latestPrivateKey = webSocketProperties.getRsaPrivateKey();
            String latestPublicKey = webSocketProperties.getRsaPublicKey();
            if (StringUtils.isBlank(latestPrivateKey)) {
                throw new IllegalStateException("WebSocket RSA 密钥未配置，必须配置 rsaPrivateKey/rsaPublicKey");
            }
            String latestFingerprint = buildFingerprint(latestPrivateKey, latestPublicKey);
            current = cachedRsa;
            if (current == null || !latestFingerprint.equals(current.fingerprint())) {
                current = new CachedRsa(latestFingerprint, new RSA(latestPrivateKey, latestPublicKey));
                cachedRsa = current;
            }
            return current.rsa();
        }
    }

    private static String buildFingerprint(String privateKey, String publicKey) {
        return privateKey + "|" + (publicKey == null ? "" : publicKey);
    }
}
