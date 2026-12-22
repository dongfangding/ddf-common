package com.ddf.boot.common.websocket.interceptor;

import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.model.Message;

/**
 * 暴露一个对与websocket相关的传输的数据进行加密解密的实现$
 *
 * @author dongfang.ding
 * @since 2020/9/16 0016 22:37
 */
public interface EncryptProcessor {

    /**
     * 解密握手时需要的token参数
     * 如果客户端加密了的话
     *
     * @param token token 字符串
     */
    default String decryptHandshakeToken(String token) {
        return token;
    }

    /**
     * 加密要发送的消息对象
     *
     * @param message 消息内容
     * @param <T> 泛型类型
     */
    default <T> String encryptMessage(Message<T> message) {
        return JsonUtil.asString(message);
    }

    /**
     * 解密并校验接收到的消息载荷
     *
     * @param payload 收到的文本消息载荷
     * @return 解密验签后的消息对象；格式无效或验签失败时返回 {@code null}
     */
    default Message<?> decryptMessage(String payload) {
        throw new UnsupportedOperationException(
                "EncryptProcessor must implement decryptMessage when messageSecret is enabled");
    }

}
