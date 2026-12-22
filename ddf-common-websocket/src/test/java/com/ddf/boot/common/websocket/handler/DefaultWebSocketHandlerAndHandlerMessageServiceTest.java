package com.ddf.boot.common.websocket.handler;

import com.ddf.boot.common.websocket.exception.SocketSendException;
import com.ddf.boot.common.websocket.handler.impl.HandlerMessageServiceImpl;
import com.ddf.boot.common.websocket.helper.CmdDispatcher;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.interceptor.EncryptProcessor;
import com.ddf.boot.common.websocket.listeners.WebSocketHandlerListener;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import com.ddf.boot.common.websocket.service.ChannelTransferService;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DefaultWebSocketHandler} 空 principal 防御与 {@link HandlerMessageServiceImpl} 解密异常处理加固测试。
 */
class DefaultWebSocketHandlerAndHandlerMessageServiceTest {

    @Test
    void shouldSafelySkipRegistryWhenPrincipalIsNullInLifecycleCallbacks() throws Exception {
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        WebSocketHandlerListener listener = mock(WebSocketHandlerListener.class);
        DefaultWebSocketHandler handler = new DefaultWebSocketHandler(null, listener, sessionRegistry);

        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getPrincipal()).thenReturn(null);
        when(session.getId()).thenReturn("sid-null-principal");

        handler.afterConnectionEstablished(session);
        verify(sessionRegistry, never()).active(any(), any());
        verify(sessionRegistry, never()).sendMessage(any(AuthPrincipal.class), any());
        verify(listener).afterConnectionEstablished(session);

        RuntimeException transportError = new RuntimeException("io-reset");
        handler.handleTransportError(session, transportError);
        verify(sessionRegistry, never()).inactive(any(), any());
        verify(listener).handleTransportError(session, transportError);
        verify(session).close();

        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        verify(sessionRegistry, never()).inactive(any(), any());
        verify(listener).afterConnectionClosed(session, CloseStatus.NORMAL);
    }

    @Test
    void shouldCloseDecoratorRecordResponseAndNotDispatchWhenDecryptAndSendMessageAndCloseBothFail() throws Exception {
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        doAnswer(inv -> {
            Runnable task = inv.getArgument(0);
            task.run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WebSocketProperties props = new WebSocketProperties();
        props.setMessageSecret(true);

        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        EncryptProcessor encryptProcessor = mock(EncryptProcessor.class);
        when(sessionRegistry.resolveEncryptProcessor()).thenReturn(encryptProcessor);
        when(encryptProcessor.decryptMessage(any())).thenReturn(null);
        doThrow(new SocketSendException("send failed")).when(sessionRegistry)
                .sendMessageAndClose(any(WebSocketSessionWrapper.class), any(Message.class));

        CmdDispatcher cmdDispatcher = mock(CmdDispatcher.class);
        HandlerMessageServiceImpl service = new HandlerMessageServiceImpl(executor, transferService, props,
                sessionRegistry, cmdDispatcher);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-bad", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WebSocketSession delegate = mock(WebSocketSession.class);
        ConcurrentWebSocketSessionDecorator decorator = mock(ConcurrentWebSocketSessionDecorator.class);
        when(decorator.getDelegate()).thenReturn(delegate);
        WebSocketSessionWrapper wrapper = new WebSocketSessionWrapper(principal, decorator,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1000L, "10.0.0.1:8080", "127.0.0.1");

        service.handlerMessage(principal, wrapper, new TextMessage("tampered-cipher"));

        verify(decorator).close();
        verify(delegate, never()).close();
        verify(transferService).recordResponse(eq(principal), isNull(), eq("tampered-cipher"), isNull());
        verify(cmdDispatcher, never()).dispatch(any(), any(), any());
    }

    @Test
    void shouldInvokeListenerAndCloseSessionEvenWhenInactiveThrowsInHandleTransportError() throws Exception {
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        WebSocketHandlerListener listener = mock(WebSocketHandlerListener.class);
        DefaultWebSocketHandler handler = new DefaultWebSocketHandler(null, listener, sessionRegistry);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-zk-err", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getPrincipal()).thenReturn(principal);
        when(session.getId()).thenReturn("sid-zk-err");

        doThrow(new IllegalStateException("zk lock failed")).when(sessionRegistry).inactive(principal, session);
        RuntimeException transportError = new RuntimeException("socket reset");

        assertThatThrownBy(() -> handler.handleTransportError(session, transportError))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("zk lock failed");

        verify(listener).handleTransportError(session, transportError);
        verify(session).close();

        // afterConnectionClosed 也应保证 listener 执行
        assertThatThrownBy(() -> handler.afterConnectionClosed(session, CloseStatus.SERVER_ERROR))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("zk lock failed");
        verify(listener).afterConnectionClosed(session, CloseStatus.SERVER_ERROR);
    }
}
