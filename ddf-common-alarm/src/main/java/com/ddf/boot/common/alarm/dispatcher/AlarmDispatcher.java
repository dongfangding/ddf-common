package com.ddf.boot.common.alarm.dispatcher;

import com.ddf.boot.common.alarm.channel.AlarmChannel;
import com.ddf.boot.common.alarm.channel.AlarmFrequencyControl;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.MDC;

/**
 * 统一告警分发器（深模块）。
 * <p>
 * 集中承担静默窗口控制、多渠道扇出、单渠道故障隔离与同步/异步执行边界；
 * 异常、日志、分表及业务自定义触发源均通过本入口投递 {@link AlarmMessage}。
 * </p>
 *
 * @author snowball
 * @version 1.0
 */
@Slf4j
public class AlarmDispatcher {

    static final String ALARM_DISPATCHING_MDC_KEY = "ddf.alarm.dispatching";

    private static final Duration FALLBACK_SILENCE_DURATION = Duration.ofMinutes(5);

    private final List<AlarmChannel> alarmChannels;
    private final AlarmFrequencyControl frequencyControl;
    private final Executor asyncExecutor;
    private final Supplier<Duration> defaultSilenceDurationSupplier;

    /**
     * 使用固定默认静默时长构造告警分发器。
     *
     * @param alarmChannels 已注册告警渠道列表
     * @param frequencyControl 静默窗口频控实现（为空时跳过频控）
     * @param asyncExecutor 异步投递执行器（为空时降级同步执行）
     * @param defaultSilenceDuration 默认静默窗口时长（为空时回退 5 分钟）
     */
    public AlarmDispatcher(List<AlarmChannel> alarmChannels, AlarmFrequencyControl frequencyControl,
            Executor asyncExecutor, Duration defaultSilenceDuration) {
        this(alarmChannels, frequencyControl, asyncExecutor,
                () -> defaultSilenceDuration != null ? defaultSilenceDuration : FALLBACK_SILENCE_DURATION);
    }

    /**
     * 使用动态默认静默时长提供器构造告警分发器（支持配置热刷新）。
     *
     * @param alarmChannels 已注册告警渠道列表
     * @param frequencyControl 静默窗口频控实现（为空时跳过频控）
     * @param asyncExecutor 异步投递执行器（为空时降级同步执行）
     * @param defaultSilenceDurationSupplier 默认静默窗口时长提供器
     */
    public AlarmDispatcher(List<AlarmChannel> alarmChannels, AlarmFrequencyControl frequencyControl,
            Executor asyncExecutor, Supplier<Duration> defaultSilenceDurationSupplier) {
        this.alarmChannels = alarmChannels == null ? Collections.emptyList() : List.copyOf(alarmChannels);
        this.frequencyControl = frequencyControl;
        this.asyncExecutor = asyncExecutor;
        this.defaultSilenceDurationSupplier = defaultSilenceDurationSupplier != null
                ? defaultSilenceDurationSupplier : () -> FALLBACK_SILENCE_DURATION;
    }

    /**
     * 同步分发告警：先异常隔离筛选当前场景下启用的渠道，确认存在可用渠道后再做静默窗口判定，
     * 最后向启用渠道扇出投递并隔离单渠道异常。
     *
     * @param message 结构化告警消息
     * @return 分发结果摘要
     */
    public AlarmDispatchResult dispatch(AlarmMessage message) {
        if (Objects.isNull(message)) {
            return AlarmDispatchResult.skipped();
        }
        String previousDispatching = MDC.get(ALARM_DISPATCHING_MDC_KEY);
        MDC.put(ALARM_DISPATCHING_MDC_KEY, Boolean.TRUE.toString());
        try {
            List<AlarmChannel> enabledChannels = new ArrayList<>();
            Map<String, Throwable> failed = new LinkedHashMap<>();
            for (AlarmChannel channel : alarmChannels) {
                try {
                    if (channel.isEnabled(message.getScene(), message.getRouteKey())) {
                        enabledChannels.add(channel);
                    }
                } catch (Exception e) {
                    String channelType = safeChannelType(channel);
                    recordFailure(failed, channelType, e);
                    log.error("检查告警渠道启用状态失败, channel={}, scene={}, title={}",
                            channelType, message.getScene(), message.getTitle(), e);
                }
            }
            if (enabledChannels.isEmpty()) {
                if (failed.isEmpty()) {
                    return AlarmDispatchResult.skipped();
                }
                return new AlarmDispatchResult(false, Collections.emptyList(), Collections.unmodifiableMap(failed));
            }
            if (shouldSilence(message)) {
                return failed.isEmpty()
                        ? AlarmDispatchResult.silencedResult()
                        : new AlarmDispatchResult(true, Collections.emptyList(), Collections.unmodifiableMap(failed));
            }
            List<String> succeeded = new ArrayList<>();
            for (AlarmChannel channel : enabledChannels) {
                try {
                    channel.send(message);
                    succeeded.add(safeChannelType(channel));
                } catch (Exception e) {
                    String channelType = safeChannelType(channel);
                    recordFailure(failed, channelType, e);
                    log.error("发送告警失败, channel={}, scene={}, title={}",
                            channelType, message.getScene(), message.getTitle(), e);
                }
            }
            return new AlarmDispatchResult(false, Collections.unmodifiableList(succeeded),
                    Collections.unmodifiableMap(failed));
        } finally {
            if (previousDispatching == null) {
                MDC.remove(ALARM_DISPATCHING_MDC_KEY);
            } else {
                MDC.put(ALARM_DISPATCHING_MDC_KEY, previousDispatching);
            }
        }
    }

    /**
     * 异步分发告警（高并发异常/日志入口使用）。
     *
     * @param message 结构化告警消息
     */
    public void dispatchAsync(AlarmMessage message) {
        if (Objects.isNull(message)) {
            return;
        }
        if (asyncExecutor != null) {
            try {
                asyncExecutor.execute(() -> dispatch(message));
            } catch (RejectedExecutionException e) {
                log.warn("告警异步线程池已满，降级丢弃告警, scene={}, title={}, dedupKey={}",
                        message.getScene(), message.getTitle(), message.getDedupKey(), e);
            }
        } else {
            dispatch(message);
        }
    }

    private boolean shouldSilence(AlarmMessage message) {
        if (frequencyControl == null || StringUtils.isBlank(message.getDedupKey())) {
            return false;
        }
        try {
            Duration window = message.getSilenceDuration() != null
                    ? message.getSilenceDuration() : defaultSilenceDurationSupplier.get();
            if (window == null || window.isZero() || window.isNegative()) {
                return false;
            }
            return !frequencyControl.tryAcquire(message.getDedupKey(), window);
        } catch (Exception e) {
            log.warn("静默窗口检查异常，降级放行告警, dedupKey={}, scene={}, title={}",
                    message.getDedupKey(), message.getScene(), message.getTitle(), e);
            return false;
        }
    }

    private String safeChannelType(AlarmChannel channel) {
        try {
            return StringUtils.defaultIfBlank(channel.getChannelType(), "unknown");
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static void recordFailure(Map<String, Throwable> failed, String channelType, Throwable error) {
        String key = channelType;
        if (failed.containsKey(key)) {
            int index = 2;
            while (failed.containsKey(channelType + "#" + index)) {
                index++;
            }
            key = channelType + "#" + index;
        }
        failed.put(key, error);
    }
}
