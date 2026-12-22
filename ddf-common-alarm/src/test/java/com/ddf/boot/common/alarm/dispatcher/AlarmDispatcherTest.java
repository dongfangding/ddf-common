package com.ddf.boot.common.alarm.dispatcher;

import com.ddf.boot.common.alarm.channel.AlarmChannel;
import com.ddf.boot.common.alarm.channel.AlarmFrequencyControl;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * {@link AlarmDispatcher} 深模块端到端行为测试：静默窗口、场景路由、单渠道故障隔离与异步执行。
 */
class AlarmDispatcherTest {

    @Test
    void shouldFanOutOnlyToEnabledChannelsAndIsolateFailures() {
        List<String> delivered = new ArrayList<>();
        AlarmChannel failing = stubChannel("dingtalk", true, msg -> {
            throw new AlarmSendException("network timeout");
        });
        AlarmChannel disabled = stubChannel("sms", false, msg -> delivered.add("sms"));
        AlarmChannel succeeding = stubChannel("lark", true, msg -> delivered.add("lark:" + msg.getTitle()));

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(failing, disabled, succeeding), null, Runnable::run, Duration.ofMinutes(5));

        AlarmDispatchResult result = dispatcher.dispatch(AlarmMessage.of("订单失败", List.of("line1")));

        assertThat(result.isSilenced()).isFalse();
        assertThat(result.getSucceededChannels()).containsExactly("lark");
        assertThat(result.getFailedChannels()).containsKey("dingtalk");
        assertThat(result.getFailedChannels().get("dingtalk")).isInstanceOf(AlarmSendException.class);
        assertThat(delivered).containsExactly("lark:订单失败");
    }

    @Test
    void shouldApplySilenceWindowByDedupKeyAndAllowCustomDurationOrSkip() {
        Map<String, Duration> acquired = new HashMap<>();
        AlarmFrequencyControl inMemoryControl = (key, window) -> acquired.putIfAbsent(key, window) == null;
        AtomicInteger sentCount = new AtomicInteger();
        AlarmChannel channel = stubChannel("lark", true, msg -> sentCount.incrementAndGet());

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(channel), inMemoryControl, Runnable::run, Duration.ofMinutes(5));

        AlarmMessage first = AlarmMessage.builder()
                .title("异常1")
                .lines(List.of("a"))
                .dedupKey("exception:500")
                .build();
        AlarmMessage duplicate = AlarmMessage.builder()
                .title("异常1-重复")
                .lines(List.of("a"))
                .dedupKey("exception:500")
                .build();
        AlarmMessage customWindow = AlarmMessage.builder()
                .title("日志错误")
                .lines(List.of("b"))
                .dedupKey("log:OrderService")
                .silenceDuration(Duration.ofSeconds(30))
                .build();
        AlarmMessage noDedup = AlarmMessage.builder()
                .title("分表巡检")
                .scene(AlarmScene.BIZ_RESOURCE)
                .lines(List.of("c"))
                .build();

        assertThat(dispatcher.dispatch(first).isSilenced()).isFalse();
        assertThat(dispatcher.dispatch(duplicate).isSilenced()).isTrue();
        assertThat(dispatcher.dispatch(customWindow).isSilenced()).isFalse();
        assertThat(dispatcher.dispatch(noDedup).isSilenced()).isFalse();
        assertThat(dispatcher.dispatch(noDedup).isSilenced()).isFalse();

        assertThat(sentCount.get()).isEqualTo(4);
        assertThat(acquired).containsEntry("exception:500", Duration.ofMinutes(5));
        assertThat(acquired).containsEntry("log:OrderService", Duration.ofSeconds(30));
    }

    @Test
    void shouldDelegateDispatchAsyncToExecutor() {
        List<Runnable> queued = new ArrayList<>();
        AtomicInteger sentCount = new AtomicInteger();
        AlarmChannel channel = stubChannel("lark", true, msg -> sentCount.incrementAndGet());

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(channel), null, queued::add, Duration.ofMinutes(5));

        dispatcher.dispatchAsync(AlarmMessage.of("异步告警", List.of("x")));

        assertThat(sentCount.get()).isZero();
        assertThat(queued).hasSize(1);
        queued.get(0).run();
        assertThat(sentCount.get()).isEqualTo(1);
    }

    @Test
    void shouldSwallowRejectedExecutionExceptionInDispatchAsync() {
        AlarmChannel channel = stubChannel("lark", true, msg -> {
            throw new AssertionError("被拒绝的任务不应在调用线程同步执行");
        });
        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(channel),
                null,
                task -> {
                    throw new RejectedExecutionException("queue full");
                },
                Duration.ofMinutes(5));

        assertThatCode(() -> dispatcher.dispatchAsync(AlarmMessage.of("异步告警", List.of("x"))))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldFailOpenWhenFrequencyControlThrowsException() {
        AtomicInteger sentCount = new AtomicInteger();
        AlarmChannel channel = stubChannel("lark", true, msg -> sentCount.incrementAndGet());
        AlarmFrequencyControl brokenControl = (key, window) -> {
            throw new IllegalStateException("redis connection refused");
        };

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(channel), brokenControl, Runnable::run, Duration.ofMinutes(5));

        AlarmMessage message = AlarmMessage.builder()
                .title("Redis 故障期间告警")
                .lines(List.of("detail"))
                .dedupKey("exception:500")
                .build();

        AlarmDispatchResult result = dispatcher.dispatch(message);

        assertThat(result.isSilenced()).isFalse();
        assertThat(result.getSucceededChannels()).containsExactly("lark");
        assertThat(result.hasFailures()).isFalse();
        assertThat(sentCount.get()).isEqualTo(1);
    }

    @Test
    void shouldNotConsumeSilenceWindowWhenNoChannelIsEnabled() {
        AtomicInteger frequencyControlCalls = new AtomicInteger();
        AlarmFrequencyControl control = (key, window) -> {
            frequencyControlCalls.incrementAndGet();
            return true;
        };
        AlarmChannel disabled = stubChannel("lark", false, msg -> {
            throw new AssertionError("禁用渠道不应被发送");
        });

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(disabled), control, Runnable::run, Duration.ofMinutes(5));

        AlarmMessage message = AlarmMessage.builder()
                .title("无启用渠道告警")
                .lines(List.of("line"))
                .dedupKey("exception:none")
                .build();

        AlarmDispatchResult result = dispatcher.dispatch(message);

        assertThat(result).isEqualTo(AlarmDispatchResult.skipped());
        assertThat(frequencyControlCalls.get()).isZero();
    }

    @Test
    void shouldIsolateIsEnabledExceptionAndContinueDispatchingOtherChannels() {
        AtomicInteger frequencyControlCalls = new AtomicInteger();
        AlarmFrequencyControl control = (key, window) -> {
            frequencyControlCalls.incrementAndGet();
            return true;
        };
        List<String> delivered = new ArrayList<>();
        AlarmChannel brokenCheck = new AlarmChannel() {
            @Override
            public String getChannelType() {
                return "broken";
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                throw new IllegalStateException("config load failed");
            }

            @Override
            public void send(AlarmMessage message) {
                delivered.add("broken");
            }
        };
        AlarmChannel healthy = stubChannel("lark", true, msg -> delivered.add("lark:" + msg.getTitle()));

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(brokenCheck, healthy), control, Runnable::run, Duration.ofMinutes(5));

        AlarmMessage message = AlarmMessage.builder()
                .title("部分渠道异常")
                .lines(List.of("line"))
                .dedupKey("exception:partial")
                .build();

        AlarmDispatchResult result = dispatcher.dispatch(message);

        assertThat(result.isSilenced()).isFalse();
        assertThat(result.getSucceededChannels()).containsExactly("lark");
        assertThat(result.getFailedChannels()).containsKey("broken");
        assertThat(result.getFailedChannels().get("broken")).isInstanceOf(IllegalStateException.class);
        assertThat(delivered).containsExactly("lark:部分渠道异常");
        assertThat(frequencyControlCalls.get()).isEqualTo(1);
    }

    @Test
    void shouldNotConsumeSilenceWindowWhenOnlyFailingIsEnabledChannelsExist() {
        AtomicInteger frequencyControlCalls = new AtomicInteger();
        AlarmFrequencyControl control = (key, window) -> {
            frequencyControlCalls.incrementAndGet();
            return true;
        };
        AlarmChannel brokenCheck = new AlarmChannel() {
            @Override
            public String getChannelType() {
                return "broken";
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                throw new IllegalStateException("config error");
            }

            @Override
            public void send(AlarmMessage message) {
                throw new AssertionError("异常渠道不应调用 send");
            }
        };

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(brokenCheck), control, Runnable::run, Duration.ofMinutes(5));

        AlarmMessage message = AlarmMessage.builder()
                .title("全渠道检查失败")
                .lines(List.of("line"))
                .dedupKey("exception:all-broken")
                .build();

        AlarmDispatchResult result = dispatcher.dispatch(message);

        assertThat(result.isSilenced()).isFalse();
        assertThat(result.getSucceededChannels()).isEmpty();
        assertThat(result.getFailedChannels()).containsKey("broken");
        assertThat(frequencyControlCalls.get()).isZero();
    }

    @Test
    void shouldFailOpenWhenDefaultSilenceDurationSupplierThrowsException() {
        AtomicInteger sentCount = new AtomicInteger();
        AlarmChannel channel = stubChannel("lark", true, msg -> sentCount.incrementAndGet());
        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(channel),
                (key, window) -> false,
                Runnable::run,
                () -> {
                    throw new IllegalStateException("refresh scope unavailable");
                });

        AlarmMessage message = AlarmMessage.builder()
                .title("动态配置刷新异常期间告警")
                .lines(List.of("detail"))
                .dedupKey("exception:refresh")
                .build();

        AlarmDispatchResult result = dispatcher.dispatch(message);

        assertThat(result.isSilenced()).isFalse();
        assertThat(result.getSucceededChannels()).containsExactly("lark");
        assertThat(sentCount.get()).isEqualTo(1);
    }

    @Test
    void shouldPreserveAllFailuresWhenDuplicateChannelTypesFail() {
        RuntimeException err1 = new IllegalStateException("first failure");
        RuntimeException err2 = new AlarmSendException("second failure");
        RuntimeException err3 = new AlarmSendException("third failure");

        AlarmChannel checkFail = new AlarmChannel() {
            @Override
            public String getChannelType() {
                return "webhook";
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                throw err1;
            }

            @Override
            public void send(AlarmMessage message) {
            }
        };
        AlarmChannel sendFail1 = stubChannel("webhook", true, msg -> {
            throw err2;
        });
        AlarmChannel sendFail2 = stubChannel("webhook", true, msg -> {
            throw err3;
        });

        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(checkFail, sendFail1, sendFail2), null, Runnable::run, Duration.ofMinutes(5));

        AlarmDispatchResult result = dispatcher.dispatch(AlarmMessage.of("重复类型渠道失败", List.of("x")));

        assertThat(result.getFailedChannels())
                .hasSize(3)
                .containsEntry("webhook", err1)
                .containsEntry("webhook#2", err2)
                .containsEntry("webhook#3", err3);
    }

    private AlarmChannel stubChannel(String type, boolean enabled, java.util.function.Consumer<AlarmMessage> onSend) {
        return new AlarmChannel() {
            @Override
            public String getChannelType() {
                return type;
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                return enabled;
            }

            @Override
            public void send(AlarmMessage message) {
                onSend.accept(message);
            }
        };
    }
}
