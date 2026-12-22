package com.ddf.boot.common.alarm.notify;

import com.ddf.boot.common.alarm.config.AlarmProperties;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.enums.AlarmLevel;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.core.event.LogErrorEvent;
import com.ddf.boot.common.core.event.LogErrorEventPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationListener;

/**
 * 日志 ERROR 级别事件监听入口：承接 {@code ddf-common-log4j} 发布的 {@link LogErrorEvent}，
 * 转换为 {@link AlarmMessage} 后交给统一 {@link AlarmDispatcher} 分发。
 *
 * @author snowball
 * @version 1.0
 */
@RequiredArgsConstructor
public class LogErrorNotify implements ApplicationListener<LogErrorEvent> {

    private final AlarmProperties alarmProperties;
    private final AlarmDispatcher alarmDispatcher;

    @Override
    public void onApplicationEvent(LogErrorEvent event) {
        if (Objects.isNull(event) || Objects.isNull(event.getPayload())) {
            return;
        }
        if (Objects.isNull(alarmProperties) || !alarmProperties.isLogErrorEnabled()) {
            return;
        }
        alarmDispatcher.dispatchAsync(buildMessage(event.getPayload()));
    }

    AlarmMessage buildMessage(LogErrorEventPayload payload) {
        List<String> lines = new ArrayList<>();
        lines.add("【日志错误告警】");
        lines.add("时间: " + DateUtils.standardFormatSeconds(payload.getEpochSeconds()));
        lines.add("应用与主机: " + StringUtils.defaultString(payload.getApplicationName())
                + "(" + StringUtils.defaultString(payload.getHost()) + ")");
        lines.add("Logger: " + StringUtils.defaultString(payload.getLoggerName()));
        lines.add("消息: " + StringUtils.defaultString(payload.getFormattedMessage()));
        if (StringUtils.isNotBlank(payload.getStackTrace())) {
            lines.add("堆栈信息: " + payload.getStackTrace());
        }

        String appKey = StringUtils.defaultIfBlank(payload.getApplicationName(), "unknown");
        String loggerKey = StringUtils.defaultIfBlank(payload.getLoggerName(), "unknown");
        return AlarmMessage.builder()
                .title("日志错误告警")
                .scene(AlarmScene.CODE_EXCEPTION)
                .level(AlarmLevel.CRITICAL)
                .routeKey(payload.getApplicationName())
                .lines(lines)
                .atAll(true)
                .dedupKey("log:" + appKey + ":" + loggerKey)
                .silenceDuration(alarmProperties.getLogErrorSilenceDuration())
                .build();
    }
}
