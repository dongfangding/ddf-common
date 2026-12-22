package com.ddf.boot.common.websocket.helper;

import com.ddf.boot.common.websocket.enumu.InternalCmdEnum;
import com.ddf.boot.common.websocket.exception.ClientMessageCodeException;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

/**
 * 异步指令待响应追踪器
 * <p>
 * 使用 {@link CompletableFuture} 精确唤醒等待线程，取代旧版 {@code Thread.sleep(50)} 忙轮询，
 * 并保证超时或异常时立即清理占位，杜绝内存泄漏。
 *
 * @author dongfang.ding
 */
@Slf4j
public class PendingRequestTracker {

    /**
     * 未配置或配置非法时回退的默认同步等待超时毫秒数
     */
    public static final long DEFAULT_BLOCK_MILLIS = 10_000L;

    private final WebSocketProperties webSocketProperties;
    private final ConcurrentHashMap<String, CompletableFuture<MessageResponse<?>>> pendingRequests =
            new ConcurrentHashMap<>(1000);

    public PendingRequestTracker(WebSocketProperties webSocketProperties) {
        this.webSocketProperties = Objects.requireNonNull(webSocketProperties, "webSocketProperties must not be null");
    }

    /**
     * 注册待响应请求占位（应在消息发出前调用，避免快响应早于注册导致丢失）
     */
    public CompletableFuture<MessageResponse<?>> register(String requestId) {
        if (StringUtils.isBlank(requestId)) {
            throw new IllegalArgumentException("请求id不能为空!");
        }
        CompletableFuture<MessageResponse<?>> future = new CompletableFuture<>();
        CompletableFuture<MessageResponse<?>> previous = pendingRequests.put(requestId, future);
        if (previous != null && !previous.isDone()) {
            log.warn("检测到重复注册未完成的请求[{}]，取消旧等待占位以防泄漏", requestId);
            previous.cancel(false);
        }
        return future;
    }

    /**
     * 取消并移除尚未等待的占位（例如发送失败时清理）
     */
    public void cancel(String requestId) {
        if (requestId != null) {
            CompletableFuture<MessageResponse<?>> removed = pendingRequests.remove(requestId);
            if (removed != null) {
                removed.cancel(false);
            }
        }
    }

    /**
     * 判断本机是否存在对应的待响应请求
     */
    public boolean hasPending(String requestId) {
        return StringUtils.isNotBlank(requestId) && pendingRequests.containsKey(requestId);
    }

    /**
     * 判断请求是否仍处于未完成等待态
     */
    public boolean isPending(String requestId) {
        if (StringUtils.isBlank(requestId)) {
            return false;
        }
        CompletableFuture<MessageResponse<?>> future = pendingRequests.get(requestId);
        return future != null && !future.isDone();
    }

    /**
     * 填充响应并立即唤醒等待线程；若已超时清理则忽略
     */
    public void complete(String requestId, MessageResponse<?> response) {
        Objects.requireNonNull(requestId, "请求id不能为空!");
        CompletableFuture<MessageResponse<?>> future = pendingRequests.get(requestId);
        if (future == null) {
            return;
        }
        Objects.requireNonNull(response, "响应数据不能为空!");
        response.setRequestId(requestId);
        log.info("放入[{}]响应数据: {}", requestId, response);
        future.complete(response);
    }

    /**
     * 若业务策略未主动填充响应，则补齐默认响应
     */
    public void completeDefaultIfPending(Message<?> message, MessageResponse<?> response) {
        if (message == null || InternalCmdEnum.PING.name().equals(message.getCmd())) {
            return;
        }
        if (isPending(message.getRequestId())) {
            complete(message.getRequestId(), response);
        }
    }

    /**
     * 校验客户端响应状态码；若非成功状态码，先唤醒等待方返回失败响应再抛出异常
     */
    public boolean checkResponseIsSuccess(Message<?> message) {
        Objects.requireNonNull(message, "message不能为空!");
        Objects.requireNonNull(message.getRequestId(), "请求id不能为空!");
        if (Message.Type.REQUEST.equals(message.getType())) {
            return true;
        }
        if (!MessageResponse.SERVER_CODE_COMPLETE.equals(message.getCode())) {
            MessageResponse<?> messageResponse;
            if (message.getBody() != null && StringUtils.isNotBlank(message.getBody().toString())) {
                messageResponse = MessageResponse.failure(message.getRequestId(), MessageResponse.SERVER_CODE_ERROR,
                        message.getBody().toString());
            } else {
                messageResponse = MessageResponse.failure(message.getRequestId(), MessageResponse.SERVER_CODE_ERROR,
                        "客户端针对请求[%s]响应了非成功状态码[%s]，但是没有告诉我原因^_^".formatted(
                                message.getRequestId(), message.getCode()));
            }
            complete(message.getRequestId(), messageResponse);
            throw new ClientMessageCodeException(messageResponse.getMessage());
        }
        return true;
    }

    /**
     * 按默认超时等待响应
     */
    public <T> MessageResponse<T> await(String requestId) {
        return await(requestId, DEFAULT_BLOCK_MILLIS);
    }

    /**
     * 阻塞等待响应到达，受限于 {@link WebSocketProperties#getMaxSyncBlockMillions()}，超时返回 delay 并清理占位
     */
    @SuppressWarnings("unchecked")
    public <T> MessageResponse<T> await(String requestId, long blockMilliSeconds) {
        Objects.requireNonNull(requestId, "请求id不能为空!");
        long maxBlock = webSocketProperties.getMaxSyncBlockMillions();
        long effectiveTimeout = blockMilliSeconds <= 0 ? DEFAULT_BLOCK_MILLIS : blockMilliSeconds;
        if (maxBlock > 0 && effectiveTimeout > maxBlock) {
            effectiveTimeout = maxBlock;
        }
        CompletableFuture<MessageResponse<?>> future = pendingRequests.get(requestId);
        if (future == null) {
            return MessageResponse.delay(requestId);
        }
        long startNanos = System.nanoTime();
        try {
            MessageResponse<T> response = (MessageResponse<T>) future.get(effectiveTimeout, TimeUnit.MILLISECONDS);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            log.info("请求id{}阻塞{}毫秒拿到响应数据{}=>", requestId, elapsedMs, response);
            return response;
        } catch (TimeoutException e) {
            return MessageResponse.delay(requestId);
        } catch (CancellationException e) {
            log.warn("等待请求[{}]响应时请求被取消", requestId, e);
            return MessageResponse.delay(requestId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("等待请求[{}]响应时线程被中断", requestId, e);
            return MessageResponse.delay(requestId);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            log.error("等待请求[{}]响应失败", requestId, cause);
            return MessageResponse.failure(requestId, cause.getMessage());
        } finally {
            pendingRequests.remove(requestId, future);
        }
    }
}
