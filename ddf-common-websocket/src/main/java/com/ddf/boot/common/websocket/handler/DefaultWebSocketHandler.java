package com.ddf.boot.common.websocket.handler;

import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.listeners.WebSocketHandlerListener;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import java.io.IOException;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

/**
 * 自定义实现消息处理器以及事件的监听
 *
 * @author dongfang.ding
 * @since 2019/8/20 11:43
 */
@Slf4j
public class DefaultWebSocketHandler extends AbstractWebSocketHandler {

    private final HandlerMessageService handlerMessageService;
    private final WebSocketHandlerListener webSocketHandlerListener;
    private final WsSessionRegistry sessionRegistry;

    public DefaultWebSocketHandler(HandlerMessageService handlerMessageService,
            WebSocketHandlerListener webSocketHandlerListener, WsSessionRegistry sessionRegistry) {
        this.handlerMessageService = handlerMessageService;
        this.webSocketHandlerListener = webSocketHandlerListener;
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry must not be null");
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        AuthPrincipal principal = (AuthPrincipal) session.getPrincipal();
        if (principal == null) {
            log.warn("afterConnectionEstablished principal is null, sessionId={}", session.getId());
            if (webSocketHandlerListener != null) {
                webSocketHandlerListener.afterConnectionEstablished(session);
            }
            return;
        }
        log.info("[{}-{}-{}]建立连接成功.....", principal.getLoginType(), principal.getAccessKeyId(),
                principal.getAuthCode());
        sessionRegistry.active(principal, session);
        sessionRegistry.sendMessage(principal, Message.echo("现在开始可以和服务器通讯了"));
        if (webSocketHandlerListener != null) {
            webSocketHandlerListener.afterConnectionEstablished(session);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage textMessage) throws Exception {
        log.info("-----------------handleTextMessage------------------");
        AuthPrincipal principal = (AuthPrincipal) session.getPrincipal();
        if (principal == null || StringUtils.isAnyBlank(principal.getAccessKeyId(), principal.getAuthCode())) {
            session.sendMessage(Message.wrapper(Message.responseNotLogin(textMessage)));
            session.close();
            return;
        }
        log.info("[{}-{}-{}]收到消息: {}]", principal.getLoginType(), principal.getAccessKeyId(),
                principal.getAuthCode(), textMessage.getPayload());
        if (handlerMessageService != null) {
            handlerMessageService.handlerMessage(principal, sessionRegistry.get(principal), textMessage);
        }
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) throws Exception {
        log.info("-----------------handlePongMessage------------------");
        if (webSocketHandlerListener != null) {
            webSocketHandlerListener.handlePongMessage(session, message);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        AuthPrincipal principal = (AuthPrincipal) session.getPrincipal();
        try {
            if (principal == null) {
                log.warn("handleTransportError principal is null, sessionId={}", session.getId(), exception);
            } else {
                log.info("[{}-{}-{}]handleTransportError.....", principal.getLoginType(), principal.getAccessKeyId(),
                        principal.getAuthCode(), exception);
                sessionRegistry.inactive(principal, session);
            }
        } finally {
            try {
                if (webSocketHandlerListener != null) {
                    webSocketHandlerListener.handleTransportError(session, exception);
                }
            } finally {
                try {
                    session.close();
                } catch (IOException closeEx) {
                    log.warn("handleTransportError 关闭 WebSocket 会话失败, sessionId={}", session.getId(), closeEx);
                }
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        AuthPrincipal principal = (AuthPrincipal) session.getPrincipal();
        try {
            if (principal == null) {
                log.warn("afterConnectionClosed principal is null, sessionId={}, CloseStatus={}", session.getId(),
                        status);
            } else {
                log.info("[{}-{}-{}]afterConnectionClosed.....CloseStatus: {}", principal.getLoginType(),
                        principal.getAccessKeyId(), principal.getAuthCode(), status);
                sessionRegistry.inactive(principal, session);
            }
        } finally {
            if (webSocketHandlerListener != null) {
                webSocketHandlerListener.afterConnectionClosed(session, status);
            }
        }
    }
}
