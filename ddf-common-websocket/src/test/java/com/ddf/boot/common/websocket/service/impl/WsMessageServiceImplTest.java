package com.ddf.boot.common.websocket.service.impl;

import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.exception.SocketSendException;
import com.ddf.boot.common.websocket.helper.PendingRequestTracker;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.interceptor.EncryptProcessor;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.MessageRequest;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link WsMessageServiceImpl} 集群转发序列化、自转发拦截、转发失败即时回传与群发隔离测试。
 */
class WsMessageServiceImplTest {

    @Test
    void shouldHandleBroadcastWithoutChannelTransferServiceAndSerializeRedirectAsJsonString() throws Exception {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        ConcurrentHashMap<AuthPrincipal, WebSocketSessionWrapper> all = new ConcurrentHashMap<>();
        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-all-1", "000000",
                AuthPrincipal.LoginType.DEVICE);
        ConcurrentWebSocketSessionDecorator wsSession = mock(ConcurrentWebSocketSessionDecorator.class);
        WebSocketSessionWrapper wrapper = new WebSocketSessionWrapper(principal, wsSession,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, NetUtils.getLocalAddress(8080), "127.0.0.1");
        all.put(principal, wrapper);
        when(sessionRegistry.getAll()).thenReturn(all);

        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());
        WsMessageServiceImpl service = new WsMessageServiceImpl(Optional.empty(), redisTemplate, env,
                mock(ThreadPoolTaskExecutor.class), List.of(), sessionRegistry, tracker);

        MessageRequest<String> request = new MessageRequest<>();
        request.setCmd("BROADCAST_CMD");
        request.setSendMode(MessageRequest.SendMode.ALL);
        request.setLoginType(AuthPrincipal.LoginType.DEVICE);
        request.setPayload("hello-all");

        MessageResponse<Object> response = service.executeCmd(request);

        assertThat(response).isNotNull();
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);
        verify(sessionRegistry).sendMessage(eq(wrapper), any(Message.class));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(redisTemplate).convertAndSend(eq(WebsocketConst.REDIRECT_CMD_TOPIC), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue()).isInstanceOf(String.class);
        MessageRequest<?> deserialized = JsonUtil.toBean((String) payloadCaptor.getValue(), MessageRequest.class);
        assertThat(deserialized.isRedirect()).isTrue();
        assertThat(deserialized.getRedirectFrom()).isEqualTo(NetUtils.getLocalAddress(8080));
    }

    @Test
    void shouldIgnoreRedirectOriginatedFromSameLocalAddress() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "9090");

        WsMessageServiceImpl service = new WsMessageServiceImpl(Optional.empty(), redisTemplate, env,
                mock(ThreadPoolTaskExecutor.class), List.of(), mock(WsSessionRegistry.class),
                new PendingRequestTracker(new WebSocketProperties()));

        MessageRequest<String> request = new MessageRequest<>();
        request.setCmd("ECHO");
        request.setSendMode(MessageRequest.SendMode.ALL);
        request.setLoginType(AuthPrincipal.LoginType.DEVICE);
        request.setRedirect(true);
        request.setRedirectFrom(NetUtils.getLocalAddress(9090));

        assertThat(service.executeCmd(request)).isNull();
    }

    @Test
    void shouldFastFailOfflineInsteadOfSelfRedirectingWhenRemotePointsToLocalNode() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");
        String localAddress = NetUtils.getLocalAddress(8080);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-self", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        when(sessionRegistry.get(principal)).thenReturn(null);
        // Redis 存在陈旧记录指向本机
        when(sessionRegistry.findRemoteSession(principal)).thenReturn(new WebSocketSessionWrapper(principal, null,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, localAddress, "127.0.0.1"));

        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());
        WsMessageServiceImpl service = new WsMessageServiceImpl(Optional.empty(), redisTemplate, env,
                mock(ThreadPoolTaskExecutor.class), List.of(), sessionRegistry, tracker);

        MessageRequest<String> request = new MessageRequest<String>()
                .toSingle()
                .setCmd("SELF_CHECK")
                .setAccessKeyId("dev-self")
                .setAuthCode("000000")
                .setLoginType(AuthPrincipal.LoginType.DEVICE)
                .setAsync(false);

        MessageResponse<Object> response = service.executeCmd(request);

        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(response.getMessage()).isEqualTo("设备不在线！");
        verify(redisTemplate, never()).convertAndSend(eq(WebsocketConst.REDIRECT_CMD_TOPIC), any());
    }

    @Test
    void shouldPublishFailureToReturnMessageTopicWhenRedirectedSingleTargetIsOffline() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8081");
        String localAddress = NetUtils.getLocalAddress(8081);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-gone", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        when(sessionRegistry.get(principal)).thenReturn(null);

        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());
        WsMessageServiceImpl service = new WsMessageServiceImpl(Optional.empty(), redisTemplate, env,
                mock(ThreadPoolTaskExecutor.class), List.of(), sessionRegistry, tracker);

        Message<String> innerMessage = new Message<>(Message.Type.REQUEST, "req-redirect-offline", "SERVER", "PING",
                "hi", "app");
        MessageRequest<String> request = new MessageRequest<String>()
                .toSingle()
                .setCmd("PING")
                .setLoginType(AuthPrincipal.LoginType.DEVICE)
                .setAccessKeyId("dev-gone")
                .setAuthCode("000000")
                .setAsync(false)
                .setRedirect(true)
                .setRedirectFrom("10.0.0.99:8080")
                .setSocketSessionOn(localAddress)
                .setMessage(JsonUtil.asString(innerMessage));

        MessageResponse<Object> response = service.executeCmd(request);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(response.getRequestId()).isEqualTo("req-redirect-offline");

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(redisTemplate).convertAndSend(eq(WebsocketConst.RETURN_MESSAGE_TOPIC), captor.capture());
        MessageResponse<?> published = JsonUtil.toBean((String) captor.getValue(), MessageResponse.class);
        assertThat(published.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(published.getRequestId()).isEqualTo("req-redirect-offline");
        assertThat(published.getMessage()).isEqualTo("设备不在线！");
    }

    @Test
    void shouldPublishFailureToReturnMessageTopicWhenRedirectedSingleSendThrowsSocketSendException() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8081");
        String localAddress = NetUtils.getLocalAddress(8081);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-send-fail", "000000",
                AuthPrincipal.LoginType.DEVICE);
        ConcurrentWebSocketSessionDecorator wsSession = mock(ConcurrentWebSocketSessionDecorator.class);
        WebSocketSessionWrapper wrapper = new WebSocketSessionWrapper(principal, wsSession,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, localAddress, "127.0.0.1");

        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        when(sessionRegistry.get(principal)).thenReturn(wrapper);
        doThrow(new SocketSendException("连接不可用！！")).when(sessionRegistry)
                .sendMessage(eq(principal), any(Message.class));

        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());
        WsMessageServiceImpl service = new WsMessageServiceImpl(Optional.empty(), redisTemplate, env,
                mock(ThreadPoolTaskExecutor.class), List.of(), sessionRegistry, tracker);

        Message<String> innerMessage = new Message<>(Message.Type.REQUEST, "req-redirect-send-err", "SERVER", "PING",
                "hi", "app");
        MessageRequest<String> request = new MessageRequest<String>()
                .toSingle()
                .setCmd("PING")
                .setLoginType(AuthPrincipal.LoginType.DEVICE)
                .setAccessKeyId("dev-send-fail")
                .setAuthCode("000000")
                .setAsync(false)
                .setRedirect(true)
                .setRedirectFrom("10.0.0.99:8080")
                .setSocketSessionOn(localAddress)
                .setMessage(JsonUtil.asString(innerMessage));

        MessageResponse<Object> response = service.executeCmd(request);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(response.getRequestId()).isEqualTo("req-redirect-send-err");
        assertThat(tracker.hasPending("req-redirect-send-err")).isFalse();

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(redisTemplate).convertAndSend(eq(WebsocketConst.RETURN_MESSAGE_TOPIC), captor.capture());
        MessageResponse<?> published = JsonUtil.toBean((String) captor.getValue(), MessageResponse.class);
        assertThat(published.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(published.getRequestId()).isEqualTo("req-redirect-send-err");
        assertThat(published.getMessage()).isEqualTo("连接不可用！！");
    }

    @Test
    void shouldSerializeReturnMessageTopicPayloadAsJsonStringWhenHandlingRedirectedSingleCmd() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8081");

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-single-1", "000000",
                AuthPrincipal.LoginType.DEVICE);
        ConcurrentWebSocketSessionDecorator wsSession = mock(ConcurrentWebSocketSessionDecorator.class);
        WebSocketSessionWrapper wrapper = new WebSocketSessionWrapper(principal, wsSession,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, NetUtils.getLocalAddress(8081), "127.0.0.1");

        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        when(sessionRegistry.get(principal)).thenReturn(wrapper);

        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());
        WsMessageServiceImpl service = new WsMessageServiceImpl(Optional.empty(), redisTemplate, env,
                mock(ThreadPoolTaskExecutor.class), List.of(), sessionRegistry, tracker);

        Message<String> innerMessage = new Message<>(Message.Type.REQUEST, "req-redirect-1", "SERVER", "PING_DEV",
                "hi", "app");
        MessageRequest<String> request = new MessageRequest<>();
        request.setCmd("PING_DEV");
        request.setSendMode(MessageRequest.SendMode.SINGLE);
        request.setLoginType(AuthPrincipal.LoginType.DEVICE);
        request.setAccessKeyId("dev-single-1");
        request.setAuthCode("000000");
        request.setAsync(true);
        request.setRedirect(true);
        request.setRedirectFrom("10.0.0.99:8080");
        request.setSocketSessionOn(NetUtils.getLocalAddress(8081));
        request.setMessage(JsonUtil.asString(innerMessage));

        MessageResponse<Object> response = service.executeCmd(request);
        assertThat(response).isNotNull();

        ArgumentCaptor<Object> returnPayloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(redisTemplate).convertAndSend(eq(WebsocketConst.RETURN_MESSAGE_TOPIC), returnPayloadCaptor.capture());
        assertThat(returnPayloadCaptor.getValue()).isInstanceOf(String.class);
        MessageResponse<?> deserialized = JsonUtil.toBean((String) returnPayloadCaptor.getValue(),
                MessageResponse.class);
        assertThat(deserialized.getRequestId()).isEqualTo("req-redirect-1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldUseEncryptChannelAndIsolateSingleConnectionFailureDuringBroadcast() throws Exception {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenReturn(1L);

        // 缺失 server.port 时自动回退 8080 且不抛 NPE
        MockEnvironment env = new MockEnvironment();
        WebSocketProperties props = new WebSocketProperties();
        props.setMessageSecret(true);
        props.setSecretBeanName("broadcastEncrypt");
        EncryptProcessor encryptProcessor = new EncryptProcessor() {
            @Override
            public <T> String encryptMessage(Message<T> message) {
                return "ENC:" + message.getCmd();
            }
        };

        WsSessionRegistry registry = new WsSessionRegistry(props, env, redisTemplate,
                Map.of("broadcastEncrypt", encryptProcessor), null,
                Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));

        AuthPrincipal badPrincipal = AuthPrincipal.buildChannelPrincipal("dev-bad", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WebSocketSession badSession = mockOpenSession("10.0.0.1", "192.168.1.1");
        doThrow(new IOException("broken pipe")).when(badSession).sendMessage(any(TextMessage.class));
        registry.active(badPrincipal, badSession);

        AuthPrincipal goodPrincipal = AuthPrincipal.buildChannelPrincipal("dev-good", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WebSocketSession goodSession = mockOpenSession("10.0.0.1", "192.168.1.2");
        registry.active(goodPrincipal, goodSession);

        WsMessageServiceImpl service = new WsMessageServiceImpl(Optional.empty(), redisTemplate, env,
                mock(ThreadPoolTaskExecutor.class), List.of(), registry, new PendingRequestTracker(props));

        MessageRequest<String> request = new MessageRequest<>();
        request.setCmd("ALL_ENCRYPT_CMD");
        request.setSendMode(MessageRequest.SendMode.ALL);
        request.setLoginType(AuthPrincipal.LoginType.DEVICE);
        request.setPayload("secret-data");

        MessageResponse<Object> response = service.executeCmd(request);
        assertThat(response).isNotNull();
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);

        // 正常连接应收到密文而非明文
        ArgumentCaptor<TextMessage> sentCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(goodSession).sendMessage(sentCaptor.capture());
        assertThat(sentCaptor.getValue().getPayload()).isEqualTo("ENC:ALL_ENCRYPT_CMD");

        // 单连接异常绝不能阻断后续 REDIRECT_CMD_TOPIC 跨节点转发
        ArgumentCaptor<Object> redirectCaptor = ArgumentCaptor.forClass(Object.class);
        verify(redisTemplate).convertAndSend(eq(WebsocketConst.REDIRECT_CMD_TOPIC), redirectCaptor.capture());
        MessageRequest<?> forwarded = JsonUtil.toBean((String) redirectCaptor.getValue(), MessageRequest.class);
        assertThat(forwarded.getRedirectFrom()).isEqualTo(NetUtils.getLocalAddress(8080));
    }

    @Test
    void shouldPreserveLogicPrimaryKeyInChannelTransferServiceBatchRecordRequest() {
        ChannelTransferServiceImpl transferService = new ChannelTransferServiceImpl();
        ConcurrentHashMap<AuthPrincipal, WebSocketSessionWrapper> sessions = new ConcurrentHashMap<>();
        AuthPrincipal onlinePrincipal = AuthPrincipal.buildChannelPrincipal("dev-lp-1", "000000",
                AuthPrincipal.LoginType.DEVICE);
        AuthPrincipal offlinePrincipal = AuthPrincipal.buildChannelPrincipal("dev-lp-2", "000000",
                AuthPrincipal.LoginType.DEVICE);
        sessions.put(onlinePrincipal, new WebSocketSessionWrapper(onlinePrincipal, null,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, "10.0.0.1:8080", "127.0.0.1"));
        sessions.put(offlinePrincipal, new WebSocketSessionWrapper(offlinePrincipal, null,
                WebSocketSessionWrapper.STATUS_OFF_LINE, false, 1000L, "10.0.0.1:8080", "127.0.0.2"));

        MessageRequest<String> request = new MessageRequest<String>()
                .toAll()
                .setCmd("BATCH_CMD")
                .setClientChannel("app")
                .setLogicPrimaryKey("BIZ-KEY-999")
                .setPayload("payload");

        Map<AuthPrincipal, String> result = transferService.batchRecordRequest(sessions, request);
        assertThat(result).containsOnlyKeys(onlinePrincipal);
        Message<?> parsed = JsonUtil.toBean(result.get(onlinePrincipal), Message.class);
        assertThat(parsed.getLogicPrimaryKey()).isEqualTo("BIZ-KEY-999");
        assertThat(parsed.getCmd()).isEqualTo("BATCH_CMD");
    }

    private WebSocketSession mockOpenSession(String serverIp, String clientIp) {
        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(WebsocketConst.SERVER_IP, serverIp);
        attrs.put(WebsocketConst.CLIENT_REAL_IP, clientIp);
        when(session.getAttributes()).thenReturn(attrs);
        when(session.isOpen()).thenReturn(true);
        when(session.getId()).thenReturn("sid-" + clientIp);
        return session;
    }
}
