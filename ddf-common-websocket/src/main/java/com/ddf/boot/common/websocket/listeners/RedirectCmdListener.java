package com.ddf.boot.common.websocket.listeners;

import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.helper.PendingRequestTracker;
import com.ddf.boot.common.websocket.model.MessageRequest;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.service.WsMessageService;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.listener.adapter.MessageListenerAdapter;

/**
 * cmd指令转发订阅
 *
 * @author dongfang.ding
 * @since 2019/8/27 15:18
 */
@Slf4j
public class RedirectCmdListener extends MessageListenerAdapter {

    private final WsMessageService wsMessageService;
    private final PendingRequestTracker pendingRequestTracker;
    private final Executor redirectExecutor;

    public RedirectCmdListener(WsMessageService wsMessageService, PendingRequestTracker pendingRequestTracker,
            Executor redirectExecutor) {
        this.wsMessageService = Objects.requireNonNull(wsMessageService, "wsMessageService must not be null");
        this.pendingRequestTracker = Objects.requireNonNull(pendingRequestTracker,
                "pendingRequestTracker must not be null");
        this.redirectExecutor = Objects.requireNonNull(redirectExecutor, "redirectExecutor must not be null");
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getChannel() == null || message.getBody() == null) {
            log.warn("收到无效的 Redis 订阅消息，忽略处理");
            return;
        }
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        log.info("====================指令转发收到消息: {}==================", payload);
        if (WebsocketConst.REDIRECT_CMD_TOPIC.equals(channel)) {
            MessageRequest<?> messageRequest;
            try {
                messageRequest = JsonUtil.toBean(message.getBody(), MessageRequest.class);
            } catch (Exception e) {
                log.error("反序列化转发指令消息失败，payload={}", payload, e);
                return;
            }
            if (messageRequest == null) {
                log.error("转发指令消息为空，不能处理....");
                return;
            }
            redirectExecutor.execute(() -> {
                try {
                    wsMessageService.executeCmd(messageRequest);
                } catch (Exception e) {
                    log.error("异步执行转发指令失败, request={}", messageRequest, e);
                }
            });
        } else if (WebsocketConst.RETURN_MESSAGE_TOPIC.equals(channel)) {
            log.info("收到转发后的指令回传数据, {}", payload);
            MessageResponse<?> messageResponse;
            try {
                messageResponse = JsonUtil.toBean(message.getBody(), MessageResponse.class);
            } catch (Exception e) {
                log.error("反序列化指令回传数据失败，payload={}", payload, e);
                return;
            }
            if (messageResponse == null) {
                log.error("返回数据为空，不能处理....");
                return;
            }
            String requestId = messageResponse.getRequestId();
            if (StringUtils.isNotBlank(requestId) && pendingRequestTracker.hasPending(requestId)) {
                log.info("指令回传数据本机能够处理，填充响应....");
                pendingRequestTracker.complete(requestId, messageResponse);
            } else {
                log.info("指令回传数据本机不能处理！");
            }
        }
    }
}
