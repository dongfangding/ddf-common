package com.ddf.boot.common.websocket.listeners;

import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.helper.PendingRequestTracker;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.MessageRequest;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import com.ddf.boot.common.websocket.service.WsMessageService;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DefaultMessage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link RedirectCmdListener} 异步卸载与反序列化异常隔离测试。
 */
class RedirectCmdListenerTest {

    @Test
    void shouldOffloadRedirectCmdExecutionOntoExecutorWithoutBlockingListenerThread() throws Exception {
        WsMessageService wsMessageService = mock(WsMessageService.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "redirect-worker-test"));
        try {
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicReference<String> executionThreadName = new AtomicReference<>();

            doAnswer(inv -> {
                executionThreadName.set(Thread.currentThread().getName());
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return MessageResponse.successWithNoneRequestId();
            }).when(wsMessageService).executeCmd(any(MessageRequest.class));

            RedirectCmdListener listener = new RedirectCmdListener(wsMessageService, tracker, executor);
            MessageRequest<String> request = new MessageRequest<String>()
                    .toSingle()
                    .setCmd("ASYNC_REDIRECT")
                    .setLoginType(AuthPrincipal.LoginType.DEVICE);
            DefaultMessage redisMsg = new DefaultMessage(
                    WebsocketConst.REDIRECT_CMD_TOPIC.getBytes(StandardCharsets.UTF_8),
                    JsonUtil.asString(request).getBytes(StandardCharsets.UTF_8));

            // onMessage 必须立刻返回，不等待 executeCmd 完成
            listener.onMessage(redisMsg, null);
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(executionThreadName.get()).isEqualTo("redirect-worker-test");
            release.countDown();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldSwallowMalformedJsonCleanlyAndCompleteValidReturnMessages() {
        WsMessageService wsMessageService = mock(WsMessageService.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());
        RedirectCmdListener listener = new RedirectCmdListener(wsMessageService, tracker, Runnable::run);

        DefaultMessage badRedirect = new DefaultMessage(
                WebsocketConst.REDIRECT_CMD_TOPIC.getBytes(StandardCharsets.UTF_8),
                "{bad-json".getBytes(StandardCharsets.UTF_8));
        DefaultMessage badReturn = new DefaultMessage(
                WebsocketConst.RETURN_MESSAGE_TOPIC.getBytes(StandardCharsets.UTF_8),
                "{bad-json".getBytes(StandardCharsets.UTF_8));

        assertThatCode(() -> listener.onMessage(badRedirect, null)).doesNotThrowAnyException();
        assertThatCode(() -> listener.onMessage(badReturn, null)).doesNotThrowAnyException();
        verify(wsMessageService, never()).executeCmd(any(MessageRequest.class));

        tracker.register("req-return-1");
        MessageResponse<String> response = MessageResponse.success("req-return-1", "done");
        DefaultMessage okReturn = new DefaultMessage(
                WebsocketConst.RETURN_MESSAGE_TOPIC.getBytes(StandardCharsets.UTF_8),
                JsonUtil.asString(response).getBytes(StandardCharsets.UTF_8));
        listener.onMessage(okReturn, null);

        MessageResponse<String> awaited = tracker.await("req-return-1", 500L);
        assertThat(awaited.getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);
        assertThat(awaited.getPayload()).isEqualTo("done");
    }
}
