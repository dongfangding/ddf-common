package com.ddf.boot.common.websocket.helper;

import cn.hutool.core.exceptions.ExceptionUtil;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.exception.ClientMessageCodeException;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.service.ChannelTransferService;
import com.ddf.boot.common.websocket.service.CmdStrategy;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.lang.Nullable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 指令分发器（Spring 托管 Bean）
 * <p>
 * 取代旧版每次 {@code new CmdAction(cmd)} 的非托管实例化（导致 {@code @Transactional} 失效并反复调用
 * {@code SpringContextHolder}），统一完成指令策略路由、状态校验、响应唤醒、日志归档与回包。
 *
 * @author dongfang.ding
 */
@Slf4j
public class CmdDispatcher {

    private final Map<String, CmdStrategy> cmdStrategies;
    private final ChannelTransferService channelTransferService;
    private final WsSessionRegistry sessionRegistry;
    private final PendingRequestTracker pendingRequestTracker;
    @Nullable
    private final TransactionTemplate transactionTemplate;

    public CmdDispatcher(Map<String, CmdStrategy> cmdStrategies, ChannelTransferService channelTransferService,
            WsSessionRegistry sessionRegistry, PendingRequestTracker pendingRequestTracker,
            @Nullable PlatformTransactionManager transactionManager) {
        this.cmdStrategies = cmdStrategies == null ? Map.of() : cmdStrategies;
        this.channelTransferService = Objects.requireNonNull(channelTransferService,
                "channelTransferService must not be null");
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry must not be null");
        this.pendingRequestTracker = Objects.requireNonNull(pendingRequestTracker,
                "pendingRequestTracker must not be null");
        this.transactionTemplate = transactionManager == null ? null : new TransactionTemplate(transactionManager);
    }

    /**
     * 分发并处理指令；若未注册对应指令策略，则默认视为成功并补齐默认响应
     */
    public <T> Message<T> dispatch(WebSocketSessionWrapper webSocketSessionWrapper, AuthPrincipal authPrincipal,
            Message<T> message) {
        if (message == null || StringUtils.isBlank(message.getRequestId())) {
            return null;
        }
        CmdStrategy cmdStrategy = message.getCmd() == null ? null : cmdStrategies.get(message.getCmd());
        if (cmdStrategy == null) {
            log.warn("[{}]没有找到对应的处理类....", message.getCmd());
        }

        boolean isSuccess = false;
        Message<T> responseMessage = message;
        try {
            pendingRequestTracker.checkResponseIsSuccess(message);
            if (cmdStrategy != null) {
                responseMessage = executeStrategy(cmdStrategy, webSocketSessionWrapper, authPrincipal, message);
            }
            isSuccess = true;
        } catch (ClientMessageCodeException e) {
            log.error("客户端响应数据错误！", e);
            try {
                channelTransferService.updateToComplete(message, false, e.getMessage(), JsonUtil.asString(message),
                        null);
            } catch (Exception updateEx) {
                log.error("记录客户端错误响应日志异常, requestId={}", message.getRequestId(), updateEx);
            }
        } catch (Exception e) {
            log.error("指令码处理失败", e);
            pendingRequestTracker.completeDefaultIfPending(message,
                    MessageResponse.failure(message.getRequestId(), e.getMessage()));
            Message<String> errorMessage = Message.Type.REQUEST.equals(message.getType())
                    ? Message.responseReceived(message, "服务端处理失败", MessageResponse.SERVER_CODE_ERROR)
                    : null;
            try {
                channelTransferService.updateToComplete(message, false, ExceptionUtil.stacktraceToString(e),
                        JsonUtil.asString(message), errorMessage == null ? null : JsonUtil.asString(errorMessage));
            } catch (Exception updateEx) {
                log.error("记录指令失败日志异常, requestId={}", message.getRequestId(), updateEx);
            }
            if (errorMessage != null) {
                try {
                    sessionRegistry.sendMessage(authPrincipal, errorMessage);
                } catch (Exception sendEx) {
                    log.error("向客户端发送错误响应失败, requestId={}", message.getRequestId(), sendEx);
                }
            }
        }

        if (isSuccess) {
            pendingRequestTracker.completeDefaultIfPending(message,
                    MessageResponse.success(message.getRequestId(), message.getBody()));
            String response = responseMessage == null ? null : JsonUtil.asString(responseMessage);
            String messageStr = JsonUtil.asString(message);
            Message<?> textMessage = responseMessage != null && !Objects.equals(response, messageStr)
                    ? responseMessage : Message.responseSuccess(message);
            String textMessageStr = JsonUtil.asString(textMessage);
            String logResponse = Message.Type.REQUEST.equals(message.getType()) ? textMessageStr : messageStr;
            try {
                channelTransferService.updateToComplete(message, true, null, logResponse, textMessageStr);
            } catch (Exception updateEx) {
                log.error("记录指令成功日志异常, requestId={}", message.getRequestId(), updateEx);
            }
            log.info("响应[{}-{}-{}]数据: {}", authPrincipal.getLoginType(), authPrincipal.getAccessKeyId(),
                    authPrincipal.getAuthCode(), textMessageStr);
            if (Message.Type.REQUEST.equals(message.getType())) {
                sessionRegistry.sendMessage(authPrincipal, textMessage);
            }
        }
        return responseMessage;
    }

    private <T> Message<T> executeStrategy(CmdStrategy cmdStrategy, WebSocketSessionWrapper webSocketSessionWrapper,
            AuthPrincipal authPrincipal, Message<T> message) {
        if (transactionTemplate == null) {
            return cmdStrategy.responseCmd(webSocketSessionWrapper, authPrincipal, message);
        }
        return transactionTemplate.execute(
                status -> cmdStrategy.responseCmd(webSocketSessionWrapper, authPrincipal, message));
    }
}
