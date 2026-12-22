package com.ddf.boot.common.log4j.appender;

import com.ddf.boot.common.core.event.LogErrorEvent;
import com.ddf.boot.common.core.event.LogErrorEventPayload;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.filter.ThresholdFilter;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.time.MutableInstant;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.SimpleMessage;
import org.apache.logging.log4j.util.SortedArrayStringMap;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ErrorInterceptorAppender} 行为测试：过滤级别、防重复/防递归与事件载荷完整性。
 */
class ErrorInterceptorAppenderTest {

    @Test
    void shouldPublishLogErrorEventForErrorAndFatalLevelsOnly() {
        List<LogErrorEvent> captured = new ArrayList<>();
        ErrorInterceptorAppender appender = new ErrorInterceptorAppender(
                "test", null, captured::add, () -> "order-service", () -> "10.0.0.8");

        appender.append(null);
        LogEvent nullLevelEvent = mock(LogEvent.class);
        when(nullLevelEvent.getLevel()).thenReturn(null);
        appender.append(nullLevelEvent);
        appender.append(buildEvent(Level.OFF, "com.example.Order", "off level", null));
        appender.append(buildEvent(Level.INFO, "com.example.Order", "normal info", null));
        appender.append(buildEvent(Level.WARN, "com.example.Order", "minor warn", null));
        appender.append(buildEvent(Level.ERROR, "com.example.Order", "db timeout", new IllegalStateException("boom")));
        appender.append(buildEvent(Level.FATAL, "com.example.Order", "fatal oom", null));

        assertThat(captured).hasSize(2);
        LogErrorEventPayload payload = captured.get(0).getPayload();
        assertThat(payload.getApplicationName()).isEqualTo("order-service");
        assertThat(payload.getHost()).isEqualTo("10.0.0.8");
        assertThat(payload.getLoggerName()).isEqualTo("com.example.Order");
        assertThat(payload.getFormattedMessage()).isEqualTo("db timeout");
        assertThat(payload.getStackTrace()).contains("IllegalStateException: boom");
        assertThat(payload.getEpochSeconds()).isEqualTo(1_700_000_000L);
        assertThat(captured.get(1).getPayload().getFormattedMessage()).isEqualTo("fatal oom");
    }

    @Test
    void shouldSuppressGlobalExceptionMarkerAndAlarmLoggers() {
        List<LogErrorEvent> captured = new ArrayList<>();
        ErrorInterceptorAppender appender = new ErrorInterceptorAppender(
                "test", null, captured::add, () -> "app", () -> "127.0.0.1");

        appender.append(buildEvent(Level.ERROR, "com.example.Web", "全局异常捕获到请求异常: NPE", null));
        appender.append(buildEvent(Level.ERROR, "com.example.Web", "全局异常捕获到告警异常: timeout", null));
        appender.append(buildEvent(Level.ERROR, "ALARM_FILE", "alarm file log", null));
        appender.append(buildEvent(Level.ERROR, "com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher", "send fail", null));
        appender.append(buildEvent(Level.ERROR, "com.ddf.boot.common.log4j.appender.ErrorInterceptorAppender", "self", null));

        assertThat(captured).isEmpty();
    }

    @Test
    void shouldSuppressReentrantErrorDuringEventPublishing() {
        List<LogErrorEvent> captured = new ArrayList<>();
        ErrorInterceptorAppender[] holder = new ErrorInterceptorAppender[1];
        holder[0] = new ErrorInterceptorAppender("test", null, event -> {
            captured.add(event);
            // 模拟监听器内部再次打印 ERROR 日志
            holder[0].append(buildEvent(Level.ERROR, "com.example.Listener", "nested error", null));
        }, () -> "app", () -> "127.0.0.1");

        holder[0].append(buildEvent(Level.ERROR, "com.example.Trigger", "outer error", null));

        assertThat(captured).hasSize(1);
        assertThat(captured.get(0).getPayload().getFormattedMessage()).isEqualTo("outer error");
    }

    @Test
    void shouldSuppressReentrantErrorDuringMessageFormattingAndAppNameResolution() {
        List<LogErrorEvent> captured = new ArrayList<>();
        ErrorInterceptorAppender[] holder = new ErrorInterceptorAppender[1];
        holder[0] = new ErrorInterceptorAppender("test", null, captured::add, () -> {
            // 模拟 resolveApplicationName 内部触发二次 ERROR 日志
            holder[0].append(buildEvent(Level.ERROR, "com.example.AppResolver", "nested app resolve error", null));
            return "app";
        }, () -> "127.0.0.1");

        Message reentrantMessage = new SimpleMessage("outer") {
            @Override
            public String getFormattedMessage() {
                holder[0].append(buildEvent(Level.ERROR, "com.example.Formatter", "nested format error", null));
                return "outer formatted";
            }
        };
        MutableInstant instant = new MutableInstant();
        instant.initFromEpochSecond(1_700_000_000L, 0);
        LogEvent outerEvent = Log4jLogEvent.newBuilder()
                .setLevel(Level.ERROR)
                .setLoggerName("com.example.Trigger")
                .setMessage(reentrantMessage)
                .setInstant(instant)
                .build();

        holder[0].append(outerEvent);

        assertThat(captured).hasSize(1);
        assertThat(captured.get(0).getPayload().getFormattedMessage()).isEqualTo("outer formatted");
    }

    @Test
    void shouldSuppressErrorLoggedInsideAlarmDispatchingContext() {
        List<LogErrorEvent> captured = new ArrayList<>();
        ErrorInterceptorAppender appender = new ErrorInterceptorAppender(
                "test", null, captured::add, () -> "app", () -> "127.0.0.1");

        SortedArrayStringMap contextData = new SortedArrayStringMap();
        contextData.putValue(ErrorInterceptorAppender.ALARM_DISPATCHING_MDC_KEY, "true");
        MutableInstant instant = new MutableInstant();
        instant.initFromEpochSecond(1_700_000_000L, 0);
        LogEvent event = Log4jLogEvent.newBuilder()
                .setLevel(Level.ERROR)
                .setLoggerName("com.example.ThirdPartyHttpClient")
                .setMessage(new SimpleMessage("http failed"))
                .setContextData(contextData)
                .setInstant(instant)
                .build();

        appender.append(event);

        assertThat(captured).isEmpty();
    }

    @Test
    void shouldCreateAppenderWithIgnoreExceptionsTrueFilterAndBlankNameGuard() {
        assertThat(ErrorInterceptorAppender.createAppender(null, null, null)).isNull();
        assertThat(ErrorInterceptorAppender.createAppender("   ", null, null)).isNull();

        Filter filter = ThresholdFilter.createFilter(Level.ERROR, Filter.Result.ACCEPT, Filter.Result.DENY);
        ErrorInterceptorAppender appender = ErrorInterceptorAppender.createAppender("ErrorInterceptor", filter, null);

        assertThat(appender).isNotNull();
        assertThat(appender.ignoreExceptions()).isTrue();
        assertThat(appender.getFilter()).isSameAs(filter);
    }

    @Test
    void shouldSwallowErrorLikeNoClassDefFoundErrorInAppend() {
        ErrorInterceptorAppender appender = new ErrorInterceptorAppender(
                "test", null,
                event -> {
                    throw new NoClassDefFoundError("com/ddf/boot/common/core/event/LogErrorEvent");
                },
                () -> "app", () -> "127.0.0.1");

        assertThatCode(() -> appender.append(buildEvent(Level.ERROR, "com.example.Order", "boom", null)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldSkipInactiveSpringContextAndCacheApplicationNameOnceResolved() {
        ConfigurableApplicationContext inactive = mock(ConfigurableApplicationContext.class);
        when(inactive.isActive()).thenReturn(false);

        LogErrorEvent sampleEvent = new LogErrorEvent(this, LogErrorEventPayload.builder().build());
        ErrorInterceptorAppender.publishToSpringContext(inactive, sampleEvent);
        verify(inactive, never()).publishEvent(sampleEvent);
        assertThat(ErrorInterceptorAppender.lookupApplicationName(inactive, () -> null)).isEmpty();

        ConfigurableApplicationContext active = mock(ConfigurableApplicationContext.class);
        ConfigurableEnvironment env = mock(ConfigurableEnvironment.class);
        when(active.isActive()).thenReturn(true);
        when(active.getEnvironment()).thenReturn(env);
        when(env.getProperty("spring.application.name", "")).thenReturn("cached-order-app");

        ErrorInterceptorAppender.publishToSpringContext(active, sampleEvent);
        verify(active, times(1)).publishEvent(sampleEvent);

        ErrorInterceptorAppender appender = ErrorInterceptorAppender.createAppender("test-cache", null, null);
        AtomicInteger lookupCount = new AtomicInteger();
        // 首次解析为空白时不缓存
        assertThat(appender.resolveApplicationName(() -> "")).isEmpty();
        // 首次解析到非空白应用名后缓存，后续调用直接命中缓存不再重复查询
        assertThat(appender.resolveApplicationName(() -> {
            lookupCount.incrementAndGet();
            return ErrorInterceptorAppender.lookupApplicationName(active, () -> null);
        })).isEqualTo("cached-order-app");
        assertThat(appender.resolveApplicationName(() -> {
            lookupCount.incrementAndGet();
            return "should-not-be-called";
        })).isEqualTo("cached-order-app");
        assertThat(lookupCount.get()).isEqualTo(1);

        // 当 Spring 容器已激活但应用名为空时，应缓存空字符串，避免每次 ERROR 日志重复查询容器
        ErrorInterceptorAppender emptyAppNameAppender = ErrorInterceptorAppender.createAppender("test-empty-cache", null, null);
        AtomicInteger emptyLookupCount = new AtomicInteger();
        assertThat(emptyAppNameAppender.resolveApplicationName(false, () -> {
            emptyLookupCount.incrementAndGet();
            return "";
        })).isEmpty();
        assertThat(emptyAppNameAppender.resolveApplicationName(true, () -> {
            emptyLookupCount.incrementAndGet();
            return "";
        })).isEmpty();
        assertThat(emptyAppNameAppender.resolveApplicationName(true, () -> {
            emptyLookupCount.incrementAndGet();
            return "should-not-query-again";
        })).isEmpty();
        assertThat(emptyLookupCount.get()).isEqualTo(2);
    }

    @Test
    void shouldSetAndRestoreThreadContextMdcToBlockAsyncReentrantLoops() {
        ThreadContext.clearAll();
        try {
            List<LogErrorEvent> captured = new ArrayList<>();
            AtomicReference<String> mdcInsideAppend = new AtomicReference<>();
            AtomicReference<LogEvent> asyncCapturedEvent = new AtomicReference<>();

            ErrorInterceptorAppender appender = new ErrorInterceptorAppender("test-mdc", null, event -> {
                captured.add(event);
                String flag = ThreadContext.get(ErrorInterceptorAppender.ALARM_DISPATCHING_MDC_KEY);
                mdcInsideAppend.set(flag);
                // 模拟 <Async>/<asyncRoot> 在调用线程快照 ThreadContext 后切到异步线程再次投递
                SortedArrayStringMap snapshot = new SortedArrayStringMap();
                if (flag != null) {
                    snapshot.putValue(ErrorInterceptorAppender.ALARM_DISPATCHING_MDC_KEY, flag);
                }
                MutableInstant instant = new MutableInstant();
                instant.initFromEpochSecond(1_700_000_000L, 0);
                asyncCapturedEvent.set(Log4jLogEvent.newBuilder()
                        .setLevel(Level.ERROR)
                        .setLoggerName("com.example.AsyncListener")
                        .setMessage(new SimpleMessage("async reentrant error"))
                        .setContextData(snapshot)
                        .setInstant(instant)
                        .build());
            }, () -> "app", () -> "127.0.0.1");

            appender.append(buildEvent(Level.ERROR, "com.example.Trigger", "outer", null));
            assertThat(mdcInsideAppend.get()).isEqualTo("true");
            assertThat(ThreadContext.get(ErrorInterceptorAppender.ALARM_DISPATCHING_MDC_KEY)).isNull();

            // 在新调用中（即使 PUBLISHING ThreadLocal 已清理，模拟跨线程执行）仍应因 MDC 标志拦截
            appender.append(asyncCapturedEvent.get());
            assertThat(captured).hasSize(1);

            // 若外层本就存在自定义值，finally 应准确恢复原值而非移除
            ThreadContext.put(ErrorInterceptorAppender.ALARM_DISPATCHING_MDC_KEY, "custom-prev");
            appender.append(buildEvent(Level.ERROR, "com.example.Trigger", "outer2", null));
            assertThat(ThreadContext.get(ErrorInterceptorAppender.ALARM_DISPATCHING_MDC_KEY)).isEqualTo("custom-prev");
        } finally {
            ThreadContext.clearAll();
        }
    }

    @Test
    void shouldShortCircuitBeforeFormattingStackTraceOrResolvingHostWhenSpringContextInactive() {
        AtomicInteger appLookupCalls = new AtomicInteger();
        AtomicInteger hostLookupCalls = new AtomicInteger();
        AtomicBoolean stackFormatted = new AtomicBoolean();
        AtomicBoolean messageFormatted = new AtomicBoolean();
        List<LogErrorEvent> captured = new ArrayList<>();

        ErrorInterceptorAppender appender = new ErrorInterceptorAppender(
                "test-inactive", null, null,
                captured::add,
                () -> {
                    appLookupCalls.incrementAndGet();
                    return "app";
                },
                () -> {
                    hostLookupCalls.incrementAndGet();
                    return "127.0.0.1";
                },
                () -> false);

        Throwable trackedThrowable = new RuntimeException("boom") {
            @Override
            public void printStackTrace(PrintWriter s) {
                stackFormatted.set(true);
                super.printStackTrace(s);
            }
        };
        Message trackedMessage = new SimpleMessage("err") {
            @Override
            public String getFormattedMessage() {
                messageFormatted.set(true);
                return super.getFormattedMessage();
            }
        };
        MutableInstant instant = new MutableInstant();
        instant.initFromEpochSecond(1_700_000_000L, 0);
        LogEvent event = Log4jLogEvent.newBuilder()
                .setLevel(Level.ERROR)
                .setLoggerName("com.example.Startup")
                .setMessage(trackedMessage)
                .setThrown(trackedThrowable)
                .setInstant(instant)
                .build();

        appender.append(event);

        assertThat(captured).isEmpty();
        assertThat(appLookupCalls.get()).isZero();
        assertThat(hostLookupCalls.get()).isZero();
        assertThat(stackFormatted.get()).isFalse();
        assertThat(messageFormatted.get()).isFalse();
    }

    @Test
    void shouldCapOversizedStackTraceWithoutSplittingSurrogatePairs() {
        String hugeMessage = "x".repeat(ErrorInterceptorAppender.MAX_STACK_TRACE_LENGTH - 40)
                + "\uD83D\uDD25".repeat(200);
        RuntimeException hugeException = new RuntimeException(hugeMessage);

        String formatted = ErrorInterceptorAppender.formatStackTrace(hugeException);

        assertThat(formatted.length()).isLessThanOrEqualTo(ErrorInterceptorAppender.MAX_STACK_TRACE_LENGTH);
        assertThat(formatted).endsWith("\n... (stack trace truncated)");
        String prefix = formatted.substring(0, formatted.length() - "\n... (stack trace truncated)".length());
        assertThat(Character.isHighSurrogate(prefix.charAt(prefix.length() - 1))).isFalse();
    }

    private LogEvent buildEvent(Level level, String loggerName, String msg, Throwable thrown) {
        MutableInstant instant = new MutableInstant();
        instant.initFromEpochSecond(1_700_000_000L, 0);
        return Log4jLogEvent.newBuilder()
                .setLevel(level)
                .setLoggerName(loggerName)
                .setMessage(new SimpleMessage(msg))
                .setThrown(thrown)
                .setInstant(instant)
                .build();
    }
}
