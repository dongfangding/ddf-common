package com.ddf.boot.common.websocket.interceptor;

import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DefaultHandshakeInterceptor} 重连时间戳判断与本机 IP 填充测试。
 */
class DefaultHandshakeInterceptorTest {

    @Test
    void shouldAllowReconnectWhenBothTimestampsAreNull() throws Exception {
        AuthPrincipal oldPrincipal = AuthPrincipal.buildChannelPrincipal("dev-1", "000000",
                AuthPrincipal.LoginType.DEVICE);
        AuthPrincipal newPrincipal = AuthPrincipal.buildChannelPrincipal("dev-1", "000000",
                AuthPrincipal.LoginType.DEVICE);
        assertThat(oldPrincipal.getTimeStamp()).isNull();
        assertThat(newPrincipal.getTimeStamp()).isNull();

        ConcurrentWebSocketSessionDecorator oldWsSession = mock(ConcurrentWebSocketSessionDecorator.class);
        WebSocketSessionWrapper oldWrapper = new WebSocketSessionWrapper(oldPrincipal, oldWsSession,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, "10.0.0.1:8080", "192.168.1.1");

        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        when(sessionRegistry.get(newPrincipal)).thenReturn(oldWrapper);

        HandshakeAuth handshakeAuth = (request, response, wsHandler, attributes, handshakeParam) -> newPrincipal;
        DefaultHandshakeInterceptor interceptor = new DefaultHandshakeInterceptor(new WebSocketProperties(),
                List.of(handshakeAuth), sessionRegistry, Clock.fixed(Instant.ofEpochMilli(2000L), ZoneOffset.UTC));

        ServletServerHttpRequest request = mockRequest();
        ServerHttpResponse response = mock(ServerHttpResponse.class);
        Map<String, Object> attributes = new HashMap<>();

        boolean allowed = interceptor.beforeHandshake(request, response, mock(WebSocketHandler.class), attributes);

        assertThat(allowed).isTrue();
        assertThat(attributes.get(WebsocketConst.SERVER_IP)).isEqualTo(NetUtils.getLocalHostAddress());
        verify(oldWsSession).sendMessage(any(TextMessage.class));
        verify(oldWsSession).close();
    }

    @Test
    void shouldRejectReconnectWhenBothHaveSameNonNullTimestamp() throws Exception {
        AuthPrincipal oldPrincipal = AuthPrincipal.buildChannelPrincipal("dev-2", "000000",
                AuthPrincipal.LoginType.DEVICE);
        oldPrincipal.setTimeStamp(1700000000000L);
        AuthPrincipal newPrincipal = AuthPrincipal.buildChannelPrincipal("dev-2", "000000",
                AuthPrincipal.LoginType.DEVICE);
        newPrincipal.setTimeStamp(1700000000000L);

        ConcurrentWebSocketSessionDecorator oldWsSession = mock(ConcurrentWebSocketSessionDecorator.class);
        WebSocketSessionWrapper oldWrapper = new WebSocketSessionWrapper(oldPrincipal, oldWsSession,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, "10.0.0.1:8080", "192.168.1.1");

        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        when(sessionRegistry.get(newPrincipal)).thenReturn(oldWrapper);

        HandshakeAuth handshakeAuth = (request, response, wsHandler, attributes, handshakeParam) -> newPrincipal;
        DefaultHandshakeInterceptor interceptor = new DefaultHandshakeInterceptor(new WebSocketProperties(),
                List.of(handshakeAuth), sessionRegistry, Clock.fixed(Instant.ofEpochMilli(2000L), ZoneOffset.UTC));

        boolean allowed = interceptor.beforeHandshake(mockRequest(), mock(ServerHttpResponse.class),
                mock(WebSocketHandler.class), new HashMap<>());

        assertThat(allowed).isFalse();
        verify(oldWsSession, never()).close();
    }

    private ServletServerHttpRequest mockRequest() {
        ServletServerHttpRequest request = mock(ServletServerHttpRequest.class);
        when(request.getServletRequest()).thenReturn(new MockHttpServletRequest());
        when(request.getHeaders()).thenReturn(new HttpHeaders());
        when(request.getRemoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 54321));
        return request;
    }
}
