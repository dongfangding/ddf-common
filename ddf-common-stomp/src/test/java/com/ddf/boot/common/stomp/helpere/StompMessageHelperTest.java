package com.ddf.boot.common.stomp.helpere;

import cn.hutool.extra.spring.SpringUtil;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.redis.request.RedisBroadcastMsg;
import com.ddf.boot.common.stomp.model.req.StompMessageRequest;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.MessageListener;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link StompMessageHelper} 非空校验、应用隔离 Topic、实例唯一节点标识与跨实例广播过滤行为测试。
 */
class StompMessageHelperTest {

    @AfterEach
    void tearDown() {
        SpringUtil springUtil = new SpringUtil();
        springUtil.postProcessBeanFactory(null);
        springUtil.setApplicationContext(null);
    }

    @Test
    @DisplayName("构造器应强校验 messagingTemplate 与 redissonClient 非空")
    void shouldRejectNullConstructorDependencies() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RedissonClient redisson = mock(RedissonClient.class);

        assertThatThrownBy(() -> new StompMessageHelper(template, null)).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("redissonClient must not be null");
        assertThatThrownBy(() -> new StompMessageHelper(null, redisson)).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("messagingTemplate must not be null");
    }

    @Test
    @DisplayName("广播 Topic 应通过 StompRedisKeyEnum + ApplicationNamedKeyGenerator 拼接应用前缀隔离多应用")
    void shouldUseApplicationPrefixedBroadcastTopicKey() {
        GenericApplicationContext ctx = new GenericApplicationContext();
        ctx.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("test", java.util.Map.of("spring.application.name", "im-service")));
        ctx.refresh();
        new SpringUtil().setApplicationContext(ctx);

        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RedissonClient redisson = mock(RedissonClient.class);
        RTopic topic = mock(RTopic.class);
        when(redisson.getTopic("im-service:stomp:broadcast")).thenReturn(topic);

        StompMessageHelper helper = new StompMessageHelper(template, redisson);

        assertThat(helper.getBroadcastTopic()).isEqualTo("im-service:stomp:broadcast");
        verify(redisson).getTopic("im-service:stomp:broadcast");
        ctx.close();
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("同机不同实例应拥有独立 instanceId，互不屏蔽广播且忽略自身回环消息")
    void shouldUseUniqueInstanceIdPerHelperAndAvoidSameHostCollision() {
        SimpMessagingTemplate templateA = mock(SimpMessagingTemplate.class);
        SimpMessagingTemplate templateB = mock(SimpMessagingTemplate.class);
        RedissonClient redissonA = mock(RedissonClient.class);
        RedissonClient redissonB = mock(RedissonClient.class);
        RTopic topicA = mock(RTopic.class);
        RTopic topicB = mock(RTopic.class);
        when(redissonA.getTopic("unknown:stomp:broadcast")).thenReturn(topicA);
        when(redissonB.getTopic("unknown:stomp:broadcast")).thenReturn(topicB);

        ArgumentCaptor<MessageListener<RedisBroadcastMsg>> listenerCaptorA = ArgumentCaptor.forClass(
                MessageListener.class);
        ArgumentCaptor<MessageListener<RedisBroadcastMsg>> listenerCaptorB = ArgumentCaptor.forClass(
                MessageListener.class);

        StompMessageHelper helperA = new StompMessageHelper(templateA, redissonA);
        StompMessageHelper helperB = new StompMessageHelper(templateB, redissonB);

        verify(topicA).addListener(eq(RedisBroadcastMsg.class), listenerCaptorA.capture());
        verify(topicB).addListener(eq(RedisBroadcastMsg.class), listenerCaptorB.capture());

        assertThat(helperA.getInstanceId()).isNotBlank();
        assertThat(helperB.getInstanceId()).isNotBlank();
        assertThat(helperA.getInstanceId()).isNotEqualTo(helperB.getInstanceId());

        StompMessageRequest<String> request = new StompMessageRequest<>();
        request.setTitle("notice");
        request.setMessageCode("MSG_001");
        request.setTopics(List.of("/topic/demo"));
        request.setData("hello");

        helperA.sendMessage(request);

        ArgumentCaptor<RedisBroadcastMsg> publishedCaptor = ArgumentCaptor.forClass(RedisBroadcastMsg.class);
        verify(topicA).publish(publishedCaptor.capture());
        RedisBroadcastMsg broadcastMsg = publishedCaptor.getValue();
        assertThat(broadcastMsg.getDelegateHost()).isEqualTo(helperA.getInstanceId());
        assertThat(broadcastMsg.isExcludeDelegate()).isTrue();

        // 模拟 Redis Pub/Sub 将同一广播投递给实例 A（自身）和实例 B（同机另一实例）
        listenerCaptorA.getValue().onMessage("unknown:stomp:broadcast", broadcastMsg);
        listenerCaptorB.getValue().onMessage("unknown:stomp:broadcast", broadcastMsg);

        // 实例 A 只应有最初 sendMessage 的一次本地推送，不应重复推送
        verify(templateA, times(1)).convertAndSend(eq("/topic/demo"), anyString());
        // 实例 B 即使同机也应收到并推送一次
        verify(templateB, times(1)).convertAndSend(eq("/topic/demo"), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("excludeDelegate 为 false 时即使来自同一实例也应执行推送")
    void shouldPushEvenToSameInstanceWhenExcludeDelegateIsFalse() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RedissonClient redisson = mock(RedissonClient.class);
        RTopic topic = mock(RTopic.class);
        when(redisson.getTopic("unknown:stomp:broadcast")).thenReturn(topic);

        ArgumentCaptor<MessageListener<RedisBroadcastMsg>> listenerCaptor = ArgumentCaptor.forClass(
                MessageListener.class);
        StompMessageHelper helper = new StompMessageHelper(template, redisson);
        verify(topic).addListener(eq(RedisBroadcastMsg.class), listenerCaptor.capture());

        StompMessageRequest<String> request = new StompMessageRequest<>();
        request.setTitle("all-nodes");
        request.setMessageCode("MSG_ALL");
        request.setTopics(List.of("/topic/all"));
        request.setData("payload");

        RedisBroadcastMsg msg = new RedisBroadcastMsg();
        msg.setDelegateHost(helper.getInstanceId());
        msg.setExcludeDelegate(false);
        msg.setMsg(JsonUtil.toJson(request));

        listenerCaptor.getValue().onMessage("unknown:stomp:broadcast", msg);

        verify(template, times(1)).convertAndSend(eq("/topic/all"), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("广播消息 delegateHost 为 null 时不应抛出 NPE，应正常推送")
    void shouldHandleNullDelegateHostSafelyWithoutNpe() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RedissonClient redisson = mock(RedissonClient.class);
        RTopic topic = mock(RTopic.class);
        when(redisson.getTopic("unknown:stomp:broadcast")).thenReturn(topic);

        ArgumentCaptor<MessageListener<RedisBroadcastMsg>> listenerCaptor = ArgumentCaptor.forClass(
                MessageListener.class);
        new StompMessageHelper(template, redisson);
        verify(topic).addListener(eq(RedisBroadcastMsg.class), listenerCaptor.capture());

        StompMessageRequest<String> request = new StompMessageRequest<>();
        request.setTitle("null-host");
        request.setMessageCode("MSG_002");
        request.setTopics(List.of("/topic/null-host"));
        request.setData("payload");

        RedisBroadcastMsg msgWithNullHost = new RedisBroadcastMsg();
        msgWithNullHost.setDelegateHost(null);
        msgWithNullHost.setExcludeDelegate(true);
        msgWithNullHost.setMsg(JsonUtil.toJson(request));

        listenerCaptor.getValue().onMessage("unknown:stomp:broadcast", msgWithNullHost);

        verify(template, times(1)).convertAndSend(eq("/topic/null-host"), anyString());
        verify(topic, never()).publish(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("广播消息体为非法 JSON 时应记录错误并吞掉异常，不中断监听器也不推送")
    void shouldHandleInvalidJsonSafelyWithoutThrowing() {
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        RedissonClient redisson = mock(RedissonClient.class);
        RTopic topic = mock(RTopic.class);
        when(redisson.getTopic("unknown:stomp:broadcast")).thenReturn(topic);

        ArgumentCaptor<MessageListener<RedisBroadcastMsg>> listenerCaptor = ArgumentCaptor.forClass(
                MessageListener.class);
        new StompMessageHelper(template, redisson);
        verify(topic).addListener(eq(RedisBroadcastMsg.class), listenerCaptor.capture());

        RedisBroadcastMsg malformedMsg = new RedisBroadcastMsg();
        malformedMsg.setDelegateHost("other-node:1");
        malformedMsg.setExcludeDelegate(true);
        malformedMsg.setMsg("{invalid-json");

        assertThatCode(() -> listenerCaptor.getValue()
                .onMessage("unknown:stomp:broadcast", malformedMsg)).doesNotThrowAnyException();
        verify(template, never()).convertAndSend(anyString(), anyString());
    }
}
