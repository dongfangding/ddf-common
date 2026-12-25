package com.ddf.boot.common.websocket.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.exception.SocketSendException;
import com.ddf.boot.common.websocket.helper.PendingRequestTracker;
import com.ddf.boot.common.websocket.helper.WsNodeAddressHelper;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.interceptor.WsMessageFilter;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.ChannelTransfer;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.MessageRequest;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.service.ChannelTransferService;
import com.ddf.boot.common.websocket.service.WsMessageService;
import com.google.common.base.Preconditions;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.time.DateUtils;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 提供rest接口允许对在线的客户端发送消息
 *
 * @author dongfang.ding
 * @since 2020-09-16
 */
@Slf4j
public class WsMessageServiceImpl implements WsMessageService {
    private final ChannelTransferService channelTransferService;
    private final StringRedisTemplate redisTemplate;
    private final Environment environment;
    private final ThreadPoolTaskExecutor batchCmdExecutor;
    private final List<WsMessageFilter> wsMessageFilters;
    private final WsSessionRegistry sessionRegistry;
    private final PendingRequestTracker pendingRequestTracker;

    public WsMessageServiceImpl(Optional<ChannelTransferService> channelTransferService,
            StringRedisTemplate redisTemplate, Environment environment, ThreadPoolTaskExecutor batchCmdExecutor,
            List<WsMessageFilter> wsMessageFilters, WsSessionRegistry sessionRegistry,
            PendingRequestTracker pendingRequestTracker) {
        this.channelTransferService = channelTransferService.orElse(null);
        this.redisTemplate = redisTemplate;
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
        this.batchCmdExecutor = batchCmdExecutor;
        this.wsMessageFilters = wsMessageFilters;
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry must not be null");
        this.pendingRequestTracker = Objects.requireNonNull(pendingRequestTracker,
                "pendingRequestTracker must not be null");
    }

    @Override
    public <T, Q> MessageResponse<T> executeCmd(List<MessageRequest<Q>> requestList) {
        if (requestList == null || requestList.isEmpty()) {
            return MessageResponse.fastFailure("参数不能为空！");
        }
        for (MessageRequest<?> messageRequest : requestList) {
            batchCmdExecutor.execute(() -> executeCmd(messageRequest));
        }
        return MessageResponse.confirm();
    }

    @Override
    public <T, Q> MessageResponse<T> executeCmd(MessageRequest<Q> request) {
        try {
            MessageResponse<T> validResponse = validRequiredParam(request);
            if (validResponse != null) {
                return validResponse;
            }

            boolean filter = filter(request);
            if (!filter) {
                return MessageResponse.unauthorized();
            }

            // 群发指令同步没有意义
            if (!MessageRequest.SendMode.SINGLE.equals(request.getSendMode())) {
                request.setAsync(false);
            }
            boolean isAll = MessageRequest.SendMode.ALL.equals(request.getSendMode());
            String localAddress = WsNodeAddressHelper.resolveLocalAddress(environment);
            if (request.isRedirect() && localAddress.equals(request.getRedirectFrom())) {
                log.warn("来自[{}]的转发数据[{}]本机不能处理！本机IP: [{}], ", request.getRedirectFrom(), request,
                        localAddress);
                return null;
            }
            if (isAll) {
                ConcurrentHashMap<AuthPrincipal, WebSocketSessionWrapper> all = sessionRegistry.getAll();
                Map<AuthPrincipal, Message<?>> messageMap = resolveBroadcastMessages(all, request);
                if (messageMap != null) {
                    messageMap.forEach((k, msg) -> {
                        try {
                            if (msg == null || !canSend(request, k)) {
                                return;
                            }
                            WebSocketSessionWrapper target = all.get(k);
                            if (target == null) {
                                return;
                            }
                            sessionRegistry.sendMessage(target, msg);
                        } catch (Exception e) {
                            log.error("群发消息至[{}]失败，已隔离单连接异常继续广播", k, e);
                        }
                    });
                }
                if (!request.isRedirect()) {
                    log.warn("本机[{}]无法处理请求数据[{}]，转发指令", localAddress, request);
                    request.setRedirect(true);
                    request.setRedirectFrom(localAddress);
                    redisTemplate.convertAndSend(WebsocketConst.REDIRECT_CMD_TOPIC, JsonUtil.asString(request));
                    return MessageResponse.successWithNoneRequestId();
                }
                return MessageResponse.successWithNoneRequestId();
            } else {
                return sendCmd(request, localAddress);
            }
        } catch (Exception e) {
            log.error("指令下发失败！指令参数: [{}]", request, e);
            return MessageResponse.fastFailure(e.getMessage());
        }
    }

    private <Q> boolean filter(MessageRequest<Q> request) {
        if (CollUtil.isNotEmpty(wsMessageFilters)) {
            for (WsMessageFilter wsMessageFilter : wsMessageFilters) {
                if (!wsMessageFilter.filter(request)) {
                    return false;
                }
            }
        }
        return true;
    }

    private <T, Q> MessageResponse<T> validRequiredParam(MessageRequest<Q> request) {
        if (request == null || request.getCmd() == null) {
            return MessageResponse.fastFailure("指令不能为空!");
        }
        if (request.getSendMode() == null) {
            return MessageResponse.fastFailure("请传入指令的发送模式， SINGLE, BATCH, ALL!");
        }
        if (request.getLoginType() == null) {
            String format = "请传入认证身份的登录方式[%s]".formatted(Arrays.toString(AuthPrincipal.LoginType.values()));
            return MessageResponse.fastFailure(format);
        }
        return null;
    }

    private <T, Q> MessageResponse<T> tryLoadByLocalCache(MessageRequest<Q> request, AuthPrincipal authPrincipal) {
        return null;
    }

    private <Q> boolean canSend(MessageRequest<Q> request, AuthPrincipal authPrincipal) {
        if (request.isCheckLastTime() && channelTransferService != null) {
            List<ChannelTransfer> preLogs = channelTransferService.getTodayLog(authPrincipal.getAccessKeyId(),
                    request.getCmd(), true);
            if (preLogs != null && !preLogs.isEmpty()) {
                if (request.getDailyMaxTimes() > 0 && preLogs.size() > request.getDailyMaxTimes()) {
                    log.warn("今日已发送次数: {}, 限额次数: {}", preLogs.size(), request.getDailyMaxTimes());
                    return false;
                }
                Date lastDate = preLogs.get(0).getCreateTime();
                if (request.getSendMinutesInterval() > 0 && DateUtils.addMinutes(lastDate,
                        request.getSendMinutesInterval()).after(new Date())) {
                    log.warn("该指令没有达到指定[{}]间隔时间，不允许再次发送！上次发送时间: {}",
                            request.getSendMinutesInterval(), lastDate);
                    return false;
                }
            }
        }
        return true;
    }

    private <T, Q> MessageResponse<T> sendCmd(MessageRequest<Q> request, String localAddress) {
        Message<?> message;
        String messageStr;
        String accessKeyId = request.getAccessKeyId();
        String authCode = request.getAuthCode();
        AuthPrincipal authPrincipal = AuthPrincipal.buildChannelPrincipal(accessKeyId, authCode,
                request.getLoginType());
        MessageResponse<T> response = tryLoadByLocalCache(request, authPrincipal);
        if (response != null) {
            return response;
        }

        if (!canSend(request, authPrincipal)) {
            return MessageResponse.fastFailure(
                    "[%s]-[%s]指令未达到发送间隔或今日次数已超限！".formatted(accessKeyId, request.getCmd()));
        }

        if (!request.isRedirect()) {
            message = Message.request(request.getCmd(), request.getClientChannel(), request.getPayload());
            message.setLogicPrimaryKey(request.getLogicPrimaryKey());
            messageStr = JsonUtil.asString(message);
        } else {
            if (!localAddress.equals(request.getSocketSessionOn())) {
                log.info("连接不在本机，无法处理转发接口!【{}】", localAddress);
                return null;
            }
            messageStr = request.getMessage();
            message = JsonUtil.toBean(request.getMessage(), Message.class);
        }
        boolean shouldAwait = shouldAwaitResponse(request);
        WebSocketSessionWrapper webSocketSessionWrapper = sessionRegistry.get(authPrincipal);
        if (webSocketSessionWrapper == null || WebSocketSessionWrapper.STATUS_OFF_LINE.equals(
                webSocketSessionWrapper.getStatus())) {
            if (request.isRedirect()) {
                return publishRedirectFailure(request, message, "设备不在线！");
            }
            webSocketSessionWrapper = sessionRegistry.findRemoteSession(authPrincipal);
            if (webSocketSessionWrapper == null) {
                return MessageResponse.fastFailure("设备不存在！");
            }
            if (WebSocketSessionWrapper.STATUS_OFF_LINE.equals(webSocketSessionWrapper.getStatus())) {
                return MessageResponse.fastFailure("设备不在线！");
            }
            if (StringUtils.isBlank(webSocketSessionWrapper.getServerAddress()) || localAddress.equals(
                    webSocketSessionWrapper.getServerAddress())) {
                log.warn("Redis 远端记录地址[{}]指向本机或为空，但本机会话不存在，跳过自转发直接返回不在线",
                        webSocketSessionWrapper.getServerAddress());
                return MessageResponse.fastFailure("设备不在线！");
            }
            log.info("设备连接在本机不存在，指令下发请求被转发..............");
            request.setRedirect(true);
            request.setRedirectFrom(localAddress);
            request.setSocketSessionOn(webSocketSessionWrapper.getServerAddress());
            request.setMessage(messageStr);
            if (shouldAwait) {
                pendingRequestTracker.register(message.getRequestId());
            }
            try {
                log.info("广播指令下发数据: {}", request);
                redisTemplate.convertAndSend(WebsocketConst.REDIRECT_CMD_TOPIC, JsonUtil.asString(request));
            } catch (RuntimeException e) {
                if (shouldAwait) {
                    pendingRequestTracker.cancel(message.getRequestId());
                }
                throw e;
            }
            return blockUntilDataFlush(request, message.getRequestId(), request.isAsync(),
                    request.getBlockMilliSeconds());
        }
        authPrincipal = webSocketSessionWrapper.getAuthPrincipal();

        if (channelTransferService != null) {
            channelTransferService.recordRequest(authPrincipal, messageStr, message, request);
        }
        if (shouldAwait) {
            pendingRequestTracker.register(message.getRequestId());
        }
        try {
            log.info("对设备[{}]下发指令: {}", accessKeyId, messageStr);
            sessionRegistry.sendMessage(authPrincipal, message);
        } catch (SocketSendException e) {
            if (shouldAwait) {
                pendingRequestTracker.cancel(message.getRequestId());
            }
            if (request.isRedirect()) {
                return publishRedirectFailure(request, message,
                        StringUtils.defaultIfBlank(e.getMessage(), "设备发送指令失败！"));
            }
            throw e;
        } catch (RuntimeException e) {
            if (shouldAwait) {
                pendingRequestTracker.cancel(message.getRequestId());
            }
            throw e;
        }
        MessageResponse<T> messageResponse = blockUntilDataFlush(request, message.getRequestId(), request.isAsync(),
                request.getBlockMilliSeconds());
        if (request.isRedirect()) {
            log.info("本次接口请求为{}转发过来，数据处理完成，广播返回数据: {}", request.getRedirectFrom(),
                    messageResponse);
            messageResponse.setRequestId(message.getRequestId());
            redisTemplate.convertAndSend(WebsocketConst.RETURN_MESSAGE_TOPIC, JsonUtil.asString(messageResponse));
        }
        return messageResponse;
    }

    private <T, Q> MessageResponse<T> publishRedirectFailure(MessageRequest<Q> request, Message<?> message,
            String errorMessage) {
        String requestId = message == null ? null : message.getRequestId();
        MessageResponse<T> failure = MessageResponse.failure(requestId, errorMessage);
        if (StringUtils.isNotBlank(requestId)) {
            log.warn("转发指令[{}]在本机执行失败，立即回传失败响应至[{}]: {}", requestId, request.getRedirectFrom(),
                    errorMessage);
            redisTemplate.convertAndSend(WebsocketConst.RETURN_MESSAGE_TOPIC, JsonUtil.asString(failure));
        }
        return failure;
    }

    private <Q> Map<AuthPrincipal, Message<?>> resolveBroadcastMessages(
            ConcurrentHashMap<AuthPrincipal, WebSocketSessionWrapper> all, MessageRequest<Q> request) {
        if (channelTransferService == null) {
            return buildBroadcastMessages(all, request);
        }
        Map<AuthPrincipal, String> rawMap = channelTransferService.batchRecordRequest(all, request);
        if (rawMap == null || rawMap.isEmpty()) {
            return Map.of();
        }
        Map<AuthPrincipal, Message<?>> messageMap = new HashMap<>(rawMap.size());
        rawMap.forEach((principal, json) -> {
            if (StringUtils.isBlank(json)) {
                return;
            }
            try {
                Message<?> parsed = JsonUtil.toBean(json, Message.class);
                if (parsed != null) {
                    messageMap.put(principal, parsed);
                }
            } catch (Exception e) {
                log.error("反序列化群发消息失败，跳过目标[{}]", principal, e);
            }
        });
        return messageMap;
    }

    private <Q> Map<AuthPrincipal, Message<?>> buildBroadcastMessages(
            ConcurrentHashMap<AuthPrincipal, WebSocketSessionWrapper> all, MessageRequest<Q> request) {
        if (all == null || all.isEmpty()) {
            return Map.of();
        }
        Map<AuthPrincipal, Message<?>> messageMap = new HashMap<>(all.size());
        for (Map.Entry<AuthPrincipal, WebSocketSessionWrapper> entry : all.entrySet()) {
            WebSocketSessionWrapper wrapper = entry.getValue();
            if (wrapper == null || WebSocketSessionWrapper.STATUS_OFF_LINE.equals(wrapper.getStatus())) {
                continue;
            }
            Message<Q> message = Message.request(request.getCmd(), request.getClientChannel(), request.getPayload());
            message.setLogicPrimaryKey(request.getLogicPrimaryKey());
            messageMap.put(entry.getKey(), message);
        }
        return messageMap;
    }

    private <Q> boolean shouldAwaitResponse(MessageRequest<Q> messageRequest) {
        return !messageRequest.isAsync() && MessageRequest.SendMode.SINGLE.equals(messageRequest.getSendMode());
    }

    private <T, Q> MessageResponse<T> blockUntilDataFlush(@NotNull MessageRequest<Q> messageRequest,
            @NotNull String requestId, boolean async, long blockMilliSeconds) {
        if (async || !MessageRequest.SendMode.SINGLE.equals(messageRequest.getSendMode())) {
            return MessageResponse.success(requestId);
        }
        Preconditions.checkNotNull(requestId, "请求id不能为空!");
        if (blockMilliSeconds <= 0) {
            return pendingRequestTracker.await(requestId);
        }
        return pendingRequestTracker.await(requestId, blockMilliSeconds);
    }
}
