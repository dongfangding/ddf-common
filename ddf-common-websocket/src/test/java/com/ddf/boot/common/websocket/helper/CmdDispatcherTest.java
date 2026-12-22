package com.ddf.boot.common.websocket.helper;

import com.ddf.boot.common.websocket.exception.SocketSendException;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.MessageResponse;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import com.ddf.boot.common.websocket.service.ChannelTransferService;
import com.ddf.boot.common.websocket.service.CmdStrategy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link CmdDispatcher} 行为测试：验证策略分发、默认响应补齐与异常隔离。
 */
class CmdDispatcherTest {

    @Test
    void shouldDispatchStrategyCompletePendingAndReplyForRequest() {
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        CmdStrategy strategy = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                return message;
            }
        };
        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("ECHO", strategy), transferService, sessionRegistry,
                tracker, null);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-1", "000000", AuthPrincipal.LoginType.DEVICE);
        Message<String> req = new Message<>(Message.Type.REQUEST, "req-1", "CLIENT", "ECHO", "hello", "app");
        tracker.register("req-1");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, req);

        MessageResponse<String> pendingResult = tracker.await("req-1", 500L);
        assertThat(pendingResult.getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);
        assertThat(pendingResult.getPayload()).isEqualTo("hello");

        verify(transferService).updateToComplete(eq(req), eq(true), isNull(), any(), any());
        verify(sessionRegistry).sendMessage(eq(principal), any(Message.class));
    }

    @Test
    void shouldIsolateStrategyExceptionAndNotifyCallerAndClient() {
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        CmdStrategy failing = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                throw new IllegalStateException("boom");
            }
        };
        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("FAIL_CMD", failing), transferService, sessionRegistry,
                tracker, null);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-2", "000000", AuthPrincipal.LoginType.DEVICE);
        Message<String> req = new Message<>(Message.Type.REQUEST, "req-fail", "CLIENT", "FAIL_CMD", "x", "app");
        tracker.register("req-fail");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, req);

        MessageResponse<Object> response = tracker.await("req-fail", 500L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(response.getMessage()).isEqualTo("boom");

        ArgumentCaptor<Message<?>> msgCaptor = ArgumentCaptor.forClass(Message.class);
        verify(sessionRegistry).sendMessage(eq(principal), msgCaptor.capture());
        assertThat(msgCaptor.getValue().getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
    }

    @Test
    void shouldNotAnnotateDispatchWithTransactionalAndShouldRollbackOnlyStrategyTransaction() throws Exception {
        assertThat(CmdDispatcher.class
                .getMethod("dispatch", WebSocketSessionWrapper.class, AuthPrincipal.class, Message.class)
                .isAnnotationPresent(Transactional.class)).isFalse();

        List<String> events = new ArrayList<>();
        RecordingTransactionManager txManager = new RecordingTransactionManager(events);
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        doAnswer(inv -> {
            events.add("updateToComplete:" + inv.getArgument(1));
            return true;
        }).when(transferService).updateToComplete(any(), anyBoolean(), any(), any(), any());
        doAnswer(inv -> {
            events.add("sendMessage");
            return null;
        }).when(sessionRegistry).sendMessage(any(AuthPrincipal.class), any(Message.class));

        CmdStrategy failingStrategy = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                events.add("strategy");
                throw new IllegalStateException("db-failure");
            }
        };

        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("TX_FAIL", failingStrategy), transferService,
                sessionRegistry, tracker, txManager);
        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-tx", "000000", AuthPrincipal.LoginType.DEVICE);
        Message<String> req = new Message<>(Message.Type.REQUEST, "req-tx-fail", "CLIENT", "TX_FAIL", "v", "app");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, req);

        // 策略异常必须触发业务事务回滚，随后在事务外写失败日志和发回包
        assertThat(events).containsExactly("begin", "strategy", "rollback", "updateToComplete:false", "sendMessage");
    }

    @Test
    void shouldCommitStrategyTransactionBeforeTransferUpdateAndSendMessage() {
        List<String> events = new ArrayList<>();
        RecordingTransactionManager txManager = new RecordingTransactionManager(events);
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        doAnswer(inv -> {
            events.add("updateToComplete:" + inv.getArgument(1));
            return true;
        }).when(transferService).updateToComplete(any(), anyBoolean(), any(), any(), any());
        doAnswer(inv -> {
            events.add("sendMessage");
            return null;
        }).when(sessionRegistry).sendMessage(any(AuthPrincipal.class), any(Message.class));

        CmdStrategy okStrategy = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                events.add("strategy");
                return message;
            }
        };

        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("TX_OK", okStrategy), transferService, sessionRegistry,
                tracker, txManager);
        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-tx2", "000000",
                AuthPrincipal.LoginType.DEVICE);
        Message<String> req = new Message<>(Message.Type.REQUEST, "req-tx-ok", "CLIENT", "TX_OK", "v", "app");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, req);

        assertThat(events).containsExactly("begin", "strategy", "commit", "updateToComplete:true", "sendMessage");
    }

    @Test
    void shouldFallbackToDefaultSuccessResponseWhenStrategyReturnsNull() {
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        CmdStrategy nullReturningStrategy = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                return null;
            }
        };

        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("NULL_CMD", nullReturningStrategy), transferService,
                sessionRegistry, tracker, null);
        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-null", "000000",
                AuthPrincipal.LoginType.DEVICE);
        Message<String> req = new Message<>(Message.Type.REQUEST, "req-null", "CLIENT", "NULL_CMD", "body", "app");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, req);

        ArgumentCaptor<Message<?>> msgCaptor = ArgumentCaptor.forClass(Message.class);
        verify(sessionRegistry).sendMessage(eq(principal), msgCaptor.capture());
        assertThat(msgCaptor.getValue()).isNotNull();
        assertThat(msgCaptor.getValue().getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);
        assertThat(msgCaptor.getValue().getRequestId()).isEqualTo("req-null");
    }

    @Test
    void shouldCompletePendingFirstAndIsolateUpdateAndSendExceptionsInCatchBranch() {
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        doThrow(new RuntimeException("db down")).when(transferService)
                .updateToComplete(any(), anyBoolean(), any(), any(), any());
        doThrow(new SocketSendException("ws closed")).when(sessionRegistry)
                .sendMessage(any(AuthPrincipal.class), any(Message.class));

        CmdStrategy failing = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                throw new IllegalStateException("internal sql detail");
            }
        };
        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("ERR_ISOLATE", failing), transferService, sessionRegistry,
                tracker, null);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-iso", "000000",
                AuthPrincipal.LoginType.DEVICE);
        Message<String> req = new Message<>(Message.Type.REQUEST, "req-iso", "CLIENT", "ERR_ISOLATE", "x", "app");
        tracker.register("req-iso");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, req);

        // 即使日志落库与发送回包全部异常，pending 等待线程也必须优先被唤醒
        MessageResponse<Object> response = tracker.await("req-iso", 500L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(response.getMessage()).isEqualTo("internal sql detail");

        // 仍会尝试向客户端发送通用错误响应，且不泄露内部异常细节
        ArgumentCaptor<Message<?>> msgCaptor = ArgumentCaptor.forClass(Message.class);
        verify(sessionRegistry).sendMessage(eq(principal), msgCaptor.capture());
        assertThat(msgCaptor.getValue().getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(msgCaptor.getValue().getBody()).isEqualTo("服务端处理失败");
    }

    @Test
    void shouldNotSendErrorResponseToClientWhenFailingMessageIsResponseType() {
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        CmdStrategy failing = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                throw new IllegalStateException("resp-handler-fail");
            }
        };
        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("RESP_FAIL", failing), transferService, sessionRegistry,
                tracker, null);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-resp", "000000",
                AuthPrincipal.LoginType.DEVICE);
        Message<String> respMsg = new Message<>(Message.Type.RESPONSE, "req-resp-1", "CLIENT", "RESP_FAIL", "ok",
                MessageResponse.SERVER_CODE_COMPLETE, "app");
        tracker.register("req-resp-1");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, respMsg);

        MessageResponse<Object> response = tracker.await("req-resp-1", 500L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        verify(transferService).updateToComplete(eq(respMsg), eq(false), any(), any(), isNull());
        verify(sessionRegistry, never()).sendMessage(any(AuthPrincipal.class), any(Message.class));
    }

    @Test
    void shouldStillSendReplyWhenUpdateToCompleteThrowsInSuccessBranch() {
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        doThrow(new RuntimeException("db timeout")).when(transferService)
                .updateToComplete(any(), eq(true), isNull(), any(), any());
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        CmdStrategy okStrategy = new CmdStrategy() {
            @Override
            public <T> Message<T> responseCmd(WebSocketSessionWrapper wrapper, AuthPrincipal principal,
                    Message<T> message) {
                return message;
            }
        };
        CmdDispatcher dispatcher = new CmdDispatcher(Map.of("OK_DB_ERR", okStrategy), transferService, sessionRegistry,
                tracker, null);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-db-ok", "000000",
                AuthPrincipal.LoginType.DEVICE);
        Message<String> req = new Message<>(Message.Type.REQUEST, "req-db-ok", "CLIENT", "OK_DB_ERR", "data", "app");
        tracker.register("req-db-ok");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, req);

        MessageResponse<String> response = tracker.await("req-db-ok", 500L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_COMPLETE);
        verify(sessionRegistry).sendMessage(eq(principal), any(Message.class));
    }

    @Test
    void shouldIsolateUpdateToCompleteExceptionInClientMessageCodeExceptionBranch() {
        ChannelTransferService transferService = mock(ChannelTransferService.class);
        doThrow(new RuntimeException("db timeout")).when(transferService)
                .updateToComplete(any(), eq(false), any(), any(), isNull());
        WsSessionRegistry sessionRegistry = mock(WsSessionRegistry.class);
        PendingRequestTracker tracker = new PendingRequestTracker(new WebSocketProperties());

        CmdDispatcher dispatcher = new CmdDispatcher(Map.of(), transferService, sessionRegistry, tracker, null);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("ak-client-err", "000000",
                AuthPrincipal.LoginType.DEVICE);
        Message<String> clientErrorResp = new Message<>(Message.Type.RESPONSE, "req-client-err", "CLIENT", "CMD_ERR",
                "bad device state", MessageResponse.SERVER_CODE_ERROR, "app");
        tracker.register("req-client-err");

        dispatcher.dispatch(new WebSocketSessionWrapper(), principal, clientErrorResp);

        MessageResponse<Object> response = tracker.await("req-client-err", 500L);
        assertThat(response.getCode()).isEqualTo(MessageResponse.SERVER_CODE_ERROR);
        assertThat(response.getMessage()).isEqualTo("bad device state");
        verify(transferService).updateToComplete(eq(clientErrorResp), eq(false), eq("bad device state"), any(),
                isNull());
        verify(sessionRegistry, never()).sendMessage(any(AuthPrincipal.class), any(Message.class));
    }

    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final List<String> events;

        private RecordingTransactionManager(List<String> events) {
            this.events = events;
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            events.add("begin");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            events.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            events.add("rollback");
        }
    }
}
