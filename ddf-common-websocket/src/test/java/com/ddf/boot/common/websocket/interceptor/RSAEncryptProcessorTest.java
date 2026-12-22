package com.ddf.boot.common.websocket.interceptor;

import cn.hutool.crypto.asymmetric.KeyType;
import cn.hutool.crypto.asymmetric.RSA;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link RSAEncryptProcessor} 纯内存对称加解密测试（不依赖 SpringContextHolder）。
 */
class RSAEncryptProcessorTest {

    @Test
    void shouldEncryptOutboundAndDecryptInboundWithWebSocketKeyPair() {
        RSA keyPair = new RSA();
        WebSocketProperties props = new WebSocketProperties();
        props.setRsaPrivateKey(keyPair.getPrivateKeyBase64());
        props.setRsaPublicKey(keyPair.getPublicKeyBase64());

        RSAEncryptProcessor processor = new RSAEncryptProcessor(props);

        // 1. 服务端出站加密（私钥加密），客户端可用对应公钥解密并得到含签名的报文
        Message<String> outbound = Message.request("SYNC_CONFIG", "app", "payload-out");
        String cipherOut = processor.encryptMessage(outbound);
        String plainOut = keyPair.decryptStrFromBcd(cipherOut, KeyType.PublicKey, StandardCharsets.UTF_8);
        Message<?> decodedOut = JsonUtil.toBean(plainOut, Message.class);
        assertThat(decodedOut.getCmd()).isEqualTo("SYNC_CONFIG");
        assertThat(decodedOut.getExtraMap()).containsKey("sign");

        // 2. 客户端入站加密（公钥加密 + HMAC 签名），服务端用同一套 WebSocket 密钥的私钥解密并验签通过
        Message<String> inbound = Message.wrapperWithSign(Message.request("REPORT_STATUS", "app", "ok"));
        String cipherIn = keyPair.encryptBcd(JsonUtil.asString(inbound), KeyType.PublicKey, StandardCharsets.UTF_8);
        Message<?> decryptedIn = processor.decryptMessage(cipherIn);
        assertThat(decryptedIn).isNotNull();
        assertThat(decryptedIn.getCmd()).isEqualTo("REPORT_STATUS");
        assertThat(decryptedIn.getBody()).isEqualTo("ok");

        // 3. 篡改签名后应验签失败返回 null
        inbound.setExtra("sign: tampered-signature");
        String tamperedCipher = keyPair.encryptBcd(JsonUtil.asString(inbound), KeyType.PublicKey,
                StandardCharsets.UTF_8);
        assertThat(processor.decryptMessage(tamperedCipher)).isNull();

        // 4. 握手 token 解密
        String tokenCipher = keyPair.encryptBcd("{\"accessKeyId\":\"ak\"}", KeyType.PublicKey, StandardCharsets.UTF_8);
        assertThat(processor.decryptHandshakeToken(tokenCipher)).isEqualTo("{\"accessKeyId\":\"ak\"}");
    }

    @Test
    void shouldFailClosedWhenDecryptMessageNotImplementedOnEncryptProcessor() {
        EncryptProcessor processor = new EncryptProcessor() {
        };
        assertThatThrownBy(() -> processor.decryptMessage("{\"cmd\":\"PING\"}"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("decryptMessage");
    }

    @Test
    void shouldReturnNullWhenSignOrCmdIsBlank() {
        RSA keyPair = new RSA();
        WebSocketProperties props = new WebSocketProperties();
        props.setRsaPrivateKey(keyPair.getPrivateKeyBase64());
        props.setRsaPublicKey(keyPair.getPublicKeyBase64());
        RSAEncryptProcessor processor = new RSAEncryptProcessor(props);

        // 缺少 sign
        Message<String> noSign = Message.request("REPORT_STATUS", "app", "ok");
        String noSignCipher = keyPair.encryptBcd(JsonUtil.asString(noSign), KeyType.PublicKey, StandardCharsets.UTF_8);
        assertThat(processor.decryptMessage(noSignCipher)).isNull();

        // cmd 为空
        Message<String> blankCmd = new Message<>(Message.Type.REQUEST, "r-1", "CLIENT", " ", "ok", "app");
        blankCmd.addExtra("sign", "some-sign");
        String blankCmdCipher = keyPair.encryptBcd(JsonUtil.asString(blankCmd), KeyType.PublicKey,
                StandardCharsets.UTF_8);
        assertThat(processor.decryptMessage(blankCmdCipher)).isNull();
    }

    @Test
    void shouldRebuildCachedRsaWhenKeyPairRotates() {
        RSA keyPair1 = new RSA();
        RSA keyPair2 = new RSA();
        WebSocketProperties props = new WebSocketProperties();
        props.setRsaPrivateKey(keyPair1.getPrivateKeyBase64());
        props.setRsaPublicKey(keyPair1.getPublicKeyBase64());
        RSAEncryptProcessor processor = new RSAEncryptProcessor(props);

        Message<String> m1 = Message.wrapperWithSign(Message.request("CMD_1", "app", "v1"));
        String c1 = keyPair1.encryptBcd(JsonUtil.asString(m1), KeyType.PublicKey, StandardCharsets.UTF_8);
        assertThat(processor.decryptMessage(c1)).isNotNull();

        // 动态轮换密钥对
        props.setRsaPrivateKey(keyPair2.getPrivateKeyBase64());
        props.setRsaPublicKey(keyPair2.getPublicKeyBase64());

        Message<String> m2 = Message.wrapperWithSign(Message.request("CMD_2", "app", "v2"));
        String c2 = keyPair2.encryptBcd(JsonUtil.asString(m2), KeyType.PublicKey, StandardCharsets.UTF_8);
        Message<?> decrypted = processor.decryptMessage(c2);
        assertThat(decrypted).isNotNull();
        assertThat(decrypted.getCmd()).isEqualTo("CMD_2");
        assertThat(decrypted.getBody()).isEqualTo("v2");
    }
}
