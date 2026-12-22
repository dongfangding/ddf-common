package com.ddf.boot.common.log4j.appender;

import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.core.event.LogErrorEvent;
import com.ddf.boot.common.core.event.LogErrorEventPayload;
import com.ddf.boot.common.core.helper.EnvironmentHelper;
import com.ddf.boot.common.core.helper.SpringContextHolder;
import java.io.PrintWriter;
import java.io.Serializable;
import java.io.Writer;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.Layout;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.plugins.Plugin;
import org.apache.logging.log4j.core.config.plugins.PluginAttribute;
import org.apache.logging.log4j.core.config.plugins.PluginElement;
import org.apache.logging.log4j.core.config.plugins.PluginFactory;
import org.apache.logging.log4j.message.Message;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Log4j2 ERROR/FATAL 级别日志拦截器。
 * <p>
 * 只负责过滤 ERROR 及以上级别日志并向 Spring 容器发布 {@link LogErrorEvent}，不直接依赖 Redis 或具体告警渠道；
 * 当业务侧同时引入 {@code ddf-common-alarm} 时，由其监听事件并经统一告警分发器投递。
 * </p>
 *
 * @author snowball
 * @version 1.0
 */
@Plugin(name = "ErrorInterceptor", category = "Core", elementType = Appender.ELEMENT_TYPE)
public class ErrorInterceptorAppender extends AbstractAppender {

    private static final String GLOBAL_EXCEPTION_LOG_MARKER = "全局异常捕获到请求异常";
    private static final String GLOBAL_ALARM_EXCEPTION_LOG_MARKER = "全局异常捕获到告警异常";
    private static final String ALARM_FILE_LOGGER_NAME = "ALARM_FILE";
    private static final String ALARM_LOGGER_PREFIX = "com.ddf.boot.common.alarm.";
    private static final String LOG4J_LOGGER_PREFIX = "com.ddf.boot.common.log4j.";
    static final String ALARM_DISPATCHING_MDC_KEY = "ddf.alarm.dispatching";
    static final int MAX_STACK_TRACE_LENGTH = 16_384;
    private static final String STACK_TRACE_TRUNCATION_SUFFIX = "\n... (stack trace truncated)";

    private static final ThreadLocal<Boolean> PUBLISHING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private final Consumer<LogErrorEvent> eventConsumer;
    private final Supplier<String> applicationNameSupplier;
    private final Supplier<String> hostSupplier;
    private final BooleanSupplier publishReadySupplier;
    private volatile String cachedApplicationName;

    /**
     * 构造不带自定义过滤器的错误日志拦截 Appender。
     *
     * @param name Appender 名称
     * @param layout 日志布局
     */
    protected ErrorInterceptorAppender(String name, Layout<? extends Serializable> layout) {
        this(name, null, layout);
    }

    /**
     * 构造带可选过滤器的错误日志拦截 Appender（默认向已激活的 Spring 容器发布 {@link LogErrorEvent}）。
     *
     * @param name Appender 名称
     * @param filter 可选 Log4j2 过滤器
     * @param layout 日志布局
     */
    protected ErrorInterceptorAppender(String name, Filter filter, Layout<? extends Serializable> layout) {
        super(name, filter, layout, true, Property.EMPTY_ARRAY);
        this.eventConsumer = ErrorInterceptorAppender::publishToSpringContext;
        this.applicationNameSupplier = this::resolveApplicationName;
        this.hostSupplier = () -> NetUtils.getLocalHostAddress(NetUtils.UNKNOWN_HOST);
        this.publishReadySupplier = ErrorInterceptorAppender::isSpringContextActive;
    }

    ErrorInterceptorAppender(String name, Layout<? extends Serializable> layout,
            Consumer<LogErrorEvent> eventConsumer, Supplier<String> applicationNameSupplier,
            Supplier<String> hostSupplier) {
        this(name, null, layout, eventConsumer, applicationNameSupplier, hostSupplier, () -> true);
    }

    ErrorInterceptorAppender(String name, Filter filter, Layout<? extends Serializable> layout,
            Consumer<LogErrorEvent> eventConsumer, Supplier<String> applicationNameSupplier,
            Supplier<String> hostSupplier) {
        this(name, filter, layout, eventConsumer, applicationNameSupplier, hostSupplier, () -> true);
    }

    ErrorInterceptorAppender(String name, Filter filter, Layout<? extends Serializable> layout,
            Consumer<LogErrorEvent> eventConsumer, Supplier<String> applicationNameSupplier,
            Supplier<String> hostSupplier, BooleanSupplier publishReadySupplier) {
        super(name, filter, layout, true, Property.EMPTY_ARRAY);
        this.eventConsumer = Objects.requireNonNull(eventConsumer, "eventConsumer");
        this.applicationNameSupplier = Objects.requireNonNull(applicationNameSupplier, "applicationNameSupplier");
        this.hostSupplier = Objects.requireNonNull(hostSupplier, "hostSupplier");
        this.publishReadySupplier = Objects.requireNonNull(publishReadySupplier, "publishReadySupplier");
    }

    @Override
    public void append(LogEvent event) {
        if (event == null || event.getLevel() == null || Level.OFF.equals(event.getLevel())
                || !event.getLevel().isMoreSpecificThan(Level.ERROR)) {
            return;
        }
        if (Boolean.TRUE.equals(PUBLISHING.get())) {
            return;
        }
        String previousDispatching = null;
        boolean contextUpdated = false;
        try {
            PUBLISHING.set(Boolean.TRUE);
            previousDispatching = ThreadContext.get(ALARM_DISPATCHING_MDC_KEY);
            ThreadContext.put(ALARM_DISPATCHING_MDC_KEY, Boolean.TRUE.toString());
            contextUpdated = true;
            if (isAlarmDispatchingContext(event)) {
                return;
            }
            final String loggerName = event.getLoggerName();
            if (isSuppressedLogger(loggerName)) {
                return;
            }
            if (!publishReadySupplier.getAsBoolean()) {
                return;
            }
            final Message message = event.getMessage();
            final String formattedMessage = message != null ? message.getFormattedMessage() : "";
            if (isSuppressedMessage(formattedMessage)) {
                return;
            }
            final long epochSeconds = event.getInstant() != null ? event.getInstant().getEpochSecond()
                    : System.currentTimeMillis() / 1000;
            final LogErrorEventPayload payload = LogErrorEventPayload.builder()
                    .applicationName(safeGet(applicationNameSupplier))
                    .host(safeGet(hostSupplier))
                    .loggerName(loggerName)
                    .formattedMessage(formattedMessage)
                    .stackTrace(formatStackTrace(event.getThrown()))
                    .epochSeconds(epochSeconds)
                    .build();
            eventConsumer.accept(new LogErrorEvent(this, payload));
        } catch (Throwable t) {
            getStatusLogger().info("ErrorInterceptorAppender 发布日志错误事件失败", t);
        } finally {
            PUBLISHING.remove();
            if (contextUpdated) {
                if (previousDispatching == null) {
                    ThreadContext.remove(ALARM_DISPATCHING_MDC_KEY);
                } else {
                    ThreadContext.put(ALARM_DISPATCHING_MDC_KEY, previousDispatching);
                }
            }
        }
    }

    /**
     * Log4j2 插件工厂方法：由 {@code log4j2.xml} 中的 {@code <ErrorInterceptor>} 标签实例化。
     *
     * @param name Appender 名称（必填）
     * @param filter 可选 Log4j2 过滤器
     * @param layout 日志输出布局
     * @return 构造完成的 Appender；名称为空时返回 {@code null}
     */
    @PluginFactory
    public static ErrorInterceptorAppender createAppender(
            @PluginAttribute("name") String name,
            @PluginElement("Filter") Filter filter,
            @PluginElement("Layout") Layout<? extends Serializable> layout) {
        if (name == null || name.isBlank()) {
            LOGGER.error("ErrorInterceptorAppender 缺少必填的 name 属性");
            return null;
        }
        return new ErrorInterceptorAppender(name, filter, layout);
    }

    private static boolean isAlarmDispatchingContext(LogEvent event) {
        return event.getContextData() != null
                && Boolean.TRUE.toString().equals(event.getContextData().getValue(ALARM_DISPATCHING_MDC_KEY));
    }

    private static boolean isSuppressedLogger(String loggerName) {
        if (loggerName == null) {
            return false;
        }
        return ALARM_FILE_LOGGER_NAME.equals(loggerName)
                || loggerName.startsWith(ALARM_LOGGER_PREFIX)
                || loggerName.startsWith(LOG4J_LOGGER_PREFIX);
    }

    private static boolean isSuppressedMessage(String formattedMessage) {
        if (formattedMessage == null) {
            return false;
        }
        return formattedMessage.contains(GLOBAL_EXCEPTION_LOG_MARKER)
                || formattedMessage.contains(GLOBAL_ALARM_EXCEPTION_LOG_MARKER);
    }

    static boolean isSpringContextActive() {
        return isSpringContextActive(SpringContextHolder.getApplicationContext());
    }

    static boolean isSpringContextActive(ApplicationContext context) {
        return context instanceof ConfigurableApplicationContext cac && cac.isActive();
    }

    static void publishToSpringContext(LogErrorEvent event) {
        publishToSpringContext(SpringContextHolder.getApplicationContext(), event);
    }

    static void publishToSpringContext(ApplicationContext context, LogErrorEvent event) {
        if (isSpringContextActive(context)) {
            ((ConfigurableApplicationContext) context).publishEvent(event);
        }
    }

    String resolveApplicationName() {
        final ApplicationContext context = SpringContextHolder.getApplicationContext();
        return resolveApplicationName(isSpringContextActive(context), () -> lookupApplicationName(
                context,
                () -> SpringContextHolder.getBeanWithStatic(EnvironmentHelper.class)));
    }

    String resolveApplicationName(Supplier<String> rawSupplier) {
        return resolveApplicationName(false, rawSupplier);
    }

    String resolveApplicationName(boolean contextActive, Supplier<String> rawSupplier) {
        final String cached = this.cachedApplicationName;
        if (cached != null) {
            return cached;
        }
        final String resolved = rawSupplier.get();
        if (resolved != null && !resolved.isBlank()) {
            this.cachedApplicationName = resolved;
            return resolved;
        }
        if (contextActive) {
            this.cachedApplicationName = "";
        }
        return "";
    }

    static String lookupApplicationName(ApplicationContext context, Supplier<EnvironmentHelper> helperSupplier) {
        if (!isSpringContextActive(context)) {
            return "";
        }
        final EnvironmentHelper helper = helperSupplier.get();
        if (helper != null && helper.getApplicationName() != null && !helper.getApplicationName().isBlank()) {
            return helper.getApplicationName();
        }
        return context.getEnvironment().getProperty("spring.application.name", "");
    }

    private static String safeGet(Supplier<String> supplier) {
        final String value = supplier.get();
        return value != null ? value : "";
    }

    static String formatStackTrace(Throwable thrown) {
        if (thrown == null) {
            return "";
        }
        final BoundedStringWriter writer = new BoundedStringWriter(MAX_STACK_TRACE_LENGTH);
        thrown.printStackTrace(new PrintWriter(writer));
        return writer.toBoundedString(STACK_TRACE_TRUNCATION_SUFFIX);
    }

    private static final class BoundedStringWriter extends Writer {
        private final StringBuilder buffer = new StringBuilder();
        private final int maxChars;
        private boolean truncated;

        private BoundedStringWriter(int maxChars) {
            this.maxChars = maxChars;
        }

        @Override
        public void write(char[] cbuf, int off, int len) {
            if (truncated || len <= 0) {
                return;
            }
            int remaining = maxChars - buffer.length();
            if (remaining <= 0) {
                truncated = true;
                return;
            }
            if (len <= remaining) {
                buffer.append(cbuf, off, len);
            } else {
                buffer.append(cbuf, off, remaining);
                truncated = true;
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        String toBoundedString(String truncationSuffix) {
            if (!truncated) {
                return buffer.toString();
            }
            int cut = Math.max(0, maxChars - truncationSuffix.length());
            if (cut < buffer.length()) {
                if (cut > 0 && Character.isHighSurrogate(buffer.charAt(cut - 1))) {
                    cut--;
                }
                buffer.setLength(cut);
            }
            buffer.append(truncationSuffix);
            return buffer.toString();
        }
    }
}
