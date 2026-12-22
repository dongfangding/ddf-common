package com.ddf.boot.common.alarm.transport;

import com.ddf.boot.common.alarm.exception.AlarmSendException;
import java.util.Map;

/**
 * Lark 机器人传输层 seam，生产环境走 HTTP POST JSON，单元测试可直接注入内存实现断言完整请求体。
 *
 * @author snowball
 * @version 1.0
 */
@FunctionalInterface
public interface LarkTransport {

    /**
     * 发送 Lark 机器人请求；网络失败或返回非 0 状态码时抛出 {@link AlarmSendException}。
     *
     * @param webhookUrl Webhook 地址
     * @param payload    完整请求体（含 timestamp、sign、msg_type 及内容）
     */
    void send(String webhookUrl, Map<String, Object> payload);

    /**
     * 默认生产传输适配器（基于 JDK {@link java.net.http.HttpClient}）。
     */
    static LarkTransport defaultTransport() {
        return DefaultLarkTransport.defaultInstance();
    }
}
