package com.ddf.boot.common.alarm.notify;

import com.ddf.boot.common.alarm.channel.AlarmChannel;
import com.ddf.boot.common.alarm.config.AlarmProperties;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.core.event.LogErrorEvent;
import com.ddf.boot.common.core.event.LogErrorEventPayload;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link LogErrorNotify} 端到端行为测试：消费 {@link LogErrorEvent}、应用独立静默窗口并走统一分发器。
 */
class LogErrorNotifyTest {

    @Test
    void shouldDispatchLogErrorWithDedicatedSilenceDurationAndLoggerKey() {
        AlarmProperties props = new AlarmProperties();
        props.setLogErrorEnabled(true);
        props.setLogErrorSilenceDuration(Duration.ofSeconds(45));

        List<AlarmMessage> delivered = new ArrayList<>();
        Map<String, Duration> acquired = new HashMap<>();
        AlarmChannel channel = new AlarmChannel() {
            @Override
            public String getChannelType() {
                return "memory";
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                return true;
            }

            @Override
            public void send(AlarmMessage message) {
                delivered.add(message);
            }
        };
        AlarmDispatcher dispatcher = new AlarmDispatcher(List.of(channel),
                (key, window) -> acquired.putIfAbsent(key, window) == null, Runnable::run, Duration.ofMinutes(5));
        LogErrorNotify notify = new LogErrorNotify(props, dispatcher);

        LogErrorEventPayload payload = LogErrorEventPayload.builder()
                .applicationName("pay-app")
                .host("10.0.0.2")
                .loggerName("com.example.PayClient")
                .formattedMessage("remote timeout")
                .stackTrace("java.net.SocketTimeoutException: read timed out")
                .epochSeconds(1_700_000_000L)
                .build();

        notify.onApplicationEvent(new LogErrorEvent(this, payload));
        notify.onApplicationEvent(new LogErrorEvent(this, payload));

        assertThat(delivered).hasSize(1);
        assertThat(acquired).containsEntry("log:pay-app:com.example.PayClient", Duration.ofSeconds(45));
        AlarmMessage msg = delivered.get(0);
        assertThat(msg.getScene()).isEqualTo(AlarmScene.CODE_EXCEPTION);
        assertThat(msg.getRouteKey()).isEqualTo("pay-app");
        assertThat(String.join("\n", msg.getLines())).contains("pay-app(10.0.0.2)", "com.example.PayClient",
                "remote timeout", "SocketTimeoutException");
    }

    @Test
    void shouldSkipWhenLogErrorDisabled() {
        AlarmProperties props = new AlarmProperties();
        props.setLogErrorEnabled(false);

        List<AlarmMessage> delivered = new ArrayList<>();
        AlarmDispatcher dispatcher = new AlarmDispatcher(List.of(new AlarmChannel() {
            @Override
            public String getChannelType() {
                return "memory";
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                return true;
            }

            @Override
            public void send(AlarmMessage message) {
                delivered.add(message);
            }
        }), null, Runnable::run, Duration.ofMinutes(5));

        LogErrorNotify notify = new LogErrorNotify(props, dispatcher);
        notify.onApplicationEvent(new LogErrorEvent(this, LogErrorEventPayload.builder()
                .loggerName("com.example.X")
                .formattedMessage("err")
                .epochSeconds(1L)
                .build()));

        assertThat(delivered).isEmpty();
    }

    @Test
    void shouldIsolateDedupKeyByApplicationNameAndFallbackToUnknown() {
        AlarmProperties props = new AlarmProperties();
        props.setLogErrorEnabled(true);
        props.setLogErrorSilenceDuration(Duration.ofSeconds(30));

        List<AlarmMessage> delivered = new ArrayList<>();
        Map<String, Duration> acquired = new HashMap<>();
        AlarmDispatcher dispatcher = new AlarmDispatcher(List.of(new AlarmChannel() {
            @Override
            public String getChannelType() {
                return "memory";
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                return true;
            }

            @Override
            public void send(AlarmMessage message) {
                delivered.add(message);
            }
        }), (key, window) -> acquired.putIfAbsent(key, window) == null, Runnable::run, Duration.ofMinutes(5));

        LogErrorNotify notify = new LogErrorNotify(props, dispatcher);
        notify.onApplicationEvent(new LogErrorEvent(this, LogErrorEventPayload.builder()
                .applicationName("pay-app")
                .loggerName("com.example.SharedClient")
                .formattedMessage("err1")
                .epochSeconds(1L)
                .build()));
        notify.onApplicationEvent(new LogErrorEvent(this, LogErrorEventPayload.builder()
                .applicationName("order-app")
                .loggerName("com.example.SharedClient")
                .formattedMessage("err2")
                .epochSeconds(2L)
                .build()));
        notify.onApplicationEvent(new LogErrorEvent(this, LogErrorEventPayload.builder()
                .applicationName("  ")
                .loggerName("com.example.SharedClient")
                .formattedMessage("err3")
                .epochSeconds(3L)
                .build()));

        assertThat(delivered).hasSize(3);
        assertThat(acquired).containsKeys("log:pay-app:com.example.SharedClient",
                "log:order-app:com.example.SharedClient", "log:unknown:com.example.SharedClient");
    }
}
