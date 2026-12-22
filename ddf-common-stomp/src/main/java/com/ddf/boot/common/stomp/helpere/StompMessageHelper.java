package com.ddf.boot.common.stomp.helpere;

import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.redis.constant.ApplicationNamedKeyGenerator;
import com.ddf.boot.common.redis.ext.RedisTopic;
import com.ddf.boot.common.redis.request.RedisBroadcastMsg;
import com.ddf.boot.common.stomp.enums.StompRedisKeyEnum;
import com.ddf.boot.common.stomp.model.dto.StompMessageProtocol;
import com.ddf.boot.common.stomp.model.req.StompMessageRequest;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RedissonClient;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/**
 * STOMP消息发送帮助类，支持WebSocket推送和基于Redis的跨实例广播
 *
 * @author Snowball
 * @version 1.0
 * @since 2026/09/08 12:08
 */
@Slf4j
public class StompMessageHelper {

    private final SimpMessagingTemplate messagingTemplate;

    private final RedissonClient redissonClient;

    private final String instanceId = NetUtils.getLocalHostAddress() + ":" + UUID.randomUUID();

    private final String broadcastTopic;

    private final RedisTopic redisTopic;

    public StompMessageHelper(SimpMessagingTemplate messagingTemplate, RedissonClient redissonClient) {
        this.messagingTemplate = Objects.requireNonNull(messagingTemplate, "messagingTemplate must not be null");
        this.redissonClient = Objects.requireNonNull(redissonClient, "redissonClient must not be null");
        this.broadcastTopic = ApplicationNamedKeyGenerator.genKey(StompRedisKeyEnum.BROADCAST.getKey());
        this.redisTopic = RedisTopic.newInstance(this.broadcastTopic, this.redissonClient);
        this.redisTopic.addListener(RedisBroadcastMsg.class,
                (channel, message) -> broadcastMsg(channel.toString(), message));
    }

    /**
     * 发送消息：通过WebSocket推送到本实例连接的客户端，同时通过Redis Pub/Sub广播到其他实例
     *
     * @param request 消息请求
     */
    public <T> void sendMessage(StompMessageRequest<T> request) {
        push(request);
        // 基于Redis Pub/Sub广播到其他实例
        broadcastViaRedis(JsonUtil.toJson(request));
    }


    private <T> void push(StompMessageRequest<T> request) {
        final String payload = buildPayload(request);
        // WebSocket推送到本实例连接的客户端
        final List<String> topics = request.getTopics();
        for (String topic : topics) {
            messagingTemplate.convertAndSend(topic, payload);
        }
    }

    /**
     * 构建STOMP消息协议体
     */
    private <T> String buildPayload(StompMessageRequest<T> request) {
        final StompMessageProtocol protocol = new StompMessageProtocol();
        protocol.setTitle(request.getTitle());
        protocol.setMessageCode(request.getMessageCode());
        protocol.setData(JsonUtil.toJson(request.getData()));
        return JsonUtil.toJson(protocol);
    }

    /**
     * 通过Redis Pub/Sub广播消息，用于多实例环境下将消息同步到其他节点的WebSocket连接
     */
    private void broadcastViaRedis(String payload) {
        try {
            final RedisBroadcastMsg msg = new RedisBroadcastMsg();
            msg.setDelegateHost(this.instanceId);
            msg.setExcludeDelegate(true);
            msg.setMsg(payload);
            redisTopic.publish(msg);
        } catch (Exception e) {
            log.error("Redis broadcast failed.. payload = {}", payload, e);
        }
    }

    String getInstanceId() {
        return this.instanceId;
    }

    String getBroadcastTopic() {
        return this.broadcastTopic;
    }

    private <T> void broadcastMsg(CharSequence channel, RedisBroadcastMsg requestMsg) {
        try {
            log.info("Redis broadcast received for topic [{}]， msg： {}", channel, requestMsg);
            final String host = requestMsg.getDelegateHost();
            final boolean isExcludeDelegate = requestMsg.isExcludeDelegate();
            if (!isExcludeDelegate || !Objects.equals(host, this.instanceId)) {
                push(JsonUtil.toBean(requestMsg.getMsg(), StompMessageRequest.class));
            }
        } catch (Exception e) {
            log.error("Redis broadcast failed for topic [{}]", channel, e);
        }
    }
}
