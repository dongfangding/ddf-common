package com.ddf.boot.common.websocket.handler.impl;

import com.ddf.boot.common.api.exception.BadRequestException;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.enumu.InternalCmdEnum;
import com.ddf.boot.common.websocket.handler.HandlerMessageService;
import com.ddf.boot.common.websocket.helper.CmdDispatcher;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import com.ddf.boot.common.websocket.service.ChannelTransferService;
import java.io.IOException;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.socket.TextMessage;

/**
 * 接收到消息之后的处理
 *
 * @author dongfang.ding
 * @since 2019/12/21
 */
@Slf4j
public class HandlerMessageServiceImpl implements HandlerMessageService {
    private final ThreadPoolTaskExecutor handlerMessagePool;
    private final ChannelTransferService channelTransferService;
    private final WebSocketProperties webSocketProperties;
    private final WsSessionRegistry sessionRegistry;
    private final CmdDispatcher cmdDispatcher;

    public HandlerMessageServiceImpl(ThreadPoolTaskExecutor handlerMessagePool,
            ChannelTransferService channelTransferService, WebSocketProperties webSocketProperties,
            WsSessionRegistry sessionRegistry, CmdDispatcher cmdDispatcher) {
        this.handlerMessagePool = Objects.requireNonNull(handlerMessagePool, "handlerMessagePool must not be null");
        this.channelTransferService = Objects.requireNonNull(channelTransferService,
                "channelTransferService must not be null");
        this.webSocketProperties = Objects.requireNonNull(webSocketProperties, "webSocketProperties must not be null");
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry must not be null");
        this.cmdDispatcher = Objects.requireNonNull(cmdDispatcher, "cmdDispatcher must not be null");
    }

    @Override
    public void handlerMessage(AuthPrincipal authPrincipal, WebSocketSessionWrapper webSocketSessionWrapper,
            TextMessage textMessage) {
        doMessageConsumer(authPrincipal, webSocketSessionWrapper, textMessage);
    }

    private void doMessageConsumer(AuthPrincipal authPrincipal, WebSocketSessionWrapper webSocketSessionWrapper,
            TextMessage textMessage) {
        handlerMessagePool.execute(() -> {
            if (InternalCmdEnum.PING.name().equals(textMessage.getPayload())) {
                try {
                    WebSocketSessionWrapper current = sessionRegistry.get(authPrincipal);
                    if (current != null && current.getWebSocketSession() != null) {
                        current.getWebSocketSession().sendMessage(new TextMessage(InternalCmdEnum.PONG.name()));
                    }
                } catch (IOException e) {
                    log.error("响应心跳包出错！", e);
                }
                return;
            }
            Message<?> message = null;
            String messageStr = textMessage.getPayload();
            try {
                if (webSocketProperties.isMessageSecret()) {
                    message = sessionRegistry.resolveEncryptProcessor().decryptMessage(textMessage.getPayload());
                    if (message == null) {
                        throw new BadRequestException("验签不通过!");
                    }
                } else {
                    message = Message.toMessage(textMessage);
                }
                messageStr = JsonUtil.asString(message);
            } catch (Exception e) {
                log.warn("客户端消息格式有误或验签不通过，length={}", textMessage.getPayloadLength());
                try {
                    sessionRegistry.sendMessageAndClose(webSocketSessionWrapper,
                            Message.echo("数据格式有误！关闭连接！"));
                } catch (Exception sendEx) {
                    log.warn("关闭非法消息连接前发送提示失败，尝试通过装饰器安全关闭会话", sendEx);
                    if (webSocketSessionWrapper != null && webSocketSessionWrapper.getWebSocketSession() != null) {
                        try {
                            webSocketSessionWrapper.getWebSocketSession().close();
                        } catch (Exception closeEx) {
                            log.warn("关闭 WebSocket 会话失败", closeEx);
                        }
                    }
                }
                channelTransferService.recordResponse(authPrincipal, null, textMessage.getPayload(), null);
                return;
            }
            try {
                if (message == null) {
                    return;
                }
                int code = channelTransferService.recordResponse(authPrincipal, message.getRequestId(), messageStr,
                        message);
                if (code == -1) {
                    sessionRegistry.sendMessage(webSocketSessionWrapper,
                            Message.responseNotMatchRequest(message));
                    log.warn("请求不匹配，requestId={}", message.getRequestId());
                    return;
                } else if (code == 1) {
                    sessionRegistry.sendMessage(webSocketSessionWrapper,
                            Message.responseRepeatRequest(message));
                    log.warn("重复请求，requestId={}", message.getRequestId());
                    return;
                }
                cmdDispatcher.dispatch(webSocketSessionWrapper, authPrincipal, message);
            } catch (Exception e) {
                log.error("处理客户端数据出错，type={}", e.getClass().getName());
            }
        });
    }
}
