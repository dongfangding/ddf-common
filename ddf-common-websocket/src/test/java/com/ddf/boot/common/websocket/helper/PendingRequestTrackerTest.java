package com.ddf.boot.common.websocket.helper;

import com.ddf.boot.common.websocket.exception.ClientMessageCodeException;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PendingRequestTracker} 行为测试：验证 CompletableFuture 精确唤醒、超时清理与异常响应传播。
 */
class PendingRequestTrackerTest {

    @Test
    void shouldWakeUpImmediatelyOnAsyncCompleteAndCleanUp() {
        WebSocketProperties props = new WebSocketProperties();
        PendingRequestTracker tracker = new PendingRequestTracker(props);

        String requestId = "req-fast-1";
        tracker.register(requestId);
        assertThat(tracker.hasPending(requestId)).isTrue();
        assertThat(tracker.isPending(requestId)).isTrue();

        CompletableFuture.runAsync(() -> tracker.complete(requestId, MessageResponse.success(requestId, "ok-data")));

        long start = System.nanoTime();
        MessageResponse<String> response = tracker.await(requestId, 3000L);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);
        assertThat(response.getPayload()).isEqualTo("ok-data");
        assertThat(elapsedMs).isLessThan(1000L);
        assertThat(tracker.hasPending(requestId)).isFalse();
    }

    @Test
    void shouldReturnDelayAndRemovePlaceholderOnTimeout() {
        WebSocketProperties props = new WebSocketProperties();
        props.setMaxSyncBlockMillions(100L);
        PendingRequestTracker tracker = new PendingRequestTracker(props);

        String requestId = "req-timeout-1";
        tracker.register(requestId);

        MessageResponse<String> response = tracker.await(requestId, 5000L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_RECEIVED);
        assertThat(tracker.hasPending(requestId)).isFalse();
    }

    @Test
    void shouldCompleteFailureAndThrowWhenClientReturnsErrorCode() {
        WebSocketProperties props = new WebSocketProperties();
        PendingRequestTracker tracker = new PendingRequestTracker(props);

        String requestId = "req-err-1";
        tracker.register(requestId);

        Message<String> errorMsg = new Message<>(Message.Type.RESPONSE, requestId, "CLIENT", "CMD_A",
                "device busy", MessageResponse.SERVER_CODE_ERROR, "app");

        assertThatThrownBy(() -> tracker.checkResponseIsSuccess(errorMsg))
                .isInstanceOf(ClientMessageCodeException.class)
                .hasMessageContaining("device busy");

        MessageResponse<Object> response = tracker.await(requestId, 1000L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(response.getMessage()).isEqualTo("device busy");
    }

    @Test
    void shouldReturnDelayGracefullyWhenPendingRequestIsCancelled() {
        WebSocketProperties props = new WebSocketProperties();
        PendingRequestTracker tracker = new PendingRequestTracker(props);

        String requestId = "req-cancel-1";
        CompletableFuture<MessageResponse<?>> future = tracker.register(requestId);
        future.cancel(false);

        MessageResponse<Object> response = tracker.await(requestId, 1000L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_RECEIVED);
        assertThat(response.getMessage()).contains(requestId);
        assertThat(tracker.hasPending(requestId)).isFalse();
    }

    @Test
    void shouldRejectBlankRequestIdAndCancelOlderIncompleteFutureOnDuplicateRegister() {
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        assertThatThrownBy(() -> tracker.register(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("请求id不能为空");
        assertThatThrownBy(() -> tracker.register(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tracker.register("   "))
                .isInstanceOf(IllegalArgumentException.class);

        CompletableFuture<MessageResponse<?>> older = tracker.register("dup-req-1");
        CompletableFuture<MessageResponse<?>> newer = tracker.register("dup-req-1");

        assertThat(older.isCancelled()).isTrue();
        assertThat(newer.isDone()).isFalse();

        tracker.complete("dup-req-1", MessageResponse.success("dup-req-1", "latest-value"));
        MessageResponse<String> result = tracker.await("dup-req-1", 500L);
        assertThat(result.getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);
        assertThat(result.getPayload()).isEqualTo("latest-value");
    }
}
