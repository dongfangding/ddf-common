package com.ddf.boot.common.alarm.notify;

import cn.hutool.core.collection.CollUtil;
import com.ddf.boot.common.alarm.config.ExceptionAlarmProperties;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.enums.AlarmLevel;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.core.event.GlobalExceptionEvent;
import com.ddf.boot.common.core.event.GlobalExceptionEventPayload;
import com.ddf.boot.common.core.util.GlobalAntMatcher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationListener;

/**
 * 全局代码异常告警监听入口：负责异常过滤规则（开关、错误码/消息忽略、URL 忽略）并将事件转换为 {@link AlarmMessage} 交给告警分发器。
 *
 * @author rebot
 * @version 1.0
 * @since 2024/06/06 10:37
 */
@RequiredArgsConstructor
public class CodeExceptionNotify implements ApplicationListener<GlobalExceptionEvent> {

    private final ExceptionAlarmProperties exceptionAlarmProperties;
    private final AlarmDispatcher alarmDispatcher;

    @Override
    public void onApplicationEvent(GlobalExceptionEvent event) {
        if (Objects.isNull(event) || Objects.isNull(event.getPayload())) {
            return;
        }
        if (Objects.isNull(exceptionAlarmProperties) || !exceptionAlarmProperties.isEnabled()) {
            return;
        }
        final GlobalExceptionEventPayload payload = event.getPayload();
        if (shouldIgnore(payload)) {
            return;
        }
        alarmDispatcher.dispatchAsync(buildMessage(payload));
    }

    private boolean shouldIgnore(GlobalExceptionEventPayload payload) {
        final List<String> ignoreUrlList = exceptionAlarmProperties.getIgnoreUrlList();
        if (CollUtil.isNotEmpty(ignoreUrlList) && StringUtils.isNotBlank(payload.getUrl())) {
            for (String pattern : ignoreUrlList) {
                if (StringUtils.isNotBlank(pattern) && GlobalAntMatcher.match(pattern, payload.getUrl())) {
                    return true;
                }
            }
        }
        final List<String> ignoreCodeOrMessageList = exceptionAlarmProperties.getIgnoreCodeOrMessageList();
        if (CollUtil.isNotEmpty(ignoreCodeOrMessageList)) {
            for (String item : ignoreCodeOrMessageList) {
                if (StringUtils.isBlank(item)) {
                    continue;
                }
                if (StringUtils.isNotBlank(payload.getErrorCode()) && item.equals(payload.getErrorCode())) {
                    return true;
                }
                if (StringUtils.isNotBlank(payload.getErrorMessage())
                        && StringUtils.contains(payload.getErrorMessage(), item)) {
                    return true;
                }
            }
        }
        return false;
    }

    AlarmMessage buildMessage(GlobalExceptionEventPayload payload) {
        long timestamp = payload.getTimestamps() != null ? payload.getTimestamps() : System.currentTimeMillis();
        List<String> lines = new ArrayList<>();
        lines.add("【服务信息】");
        lines.add("应用名称与环境: " + StringUtils.defaultString(payload.getApplicationName())
                + "[" + StringUtils.defaultString(payload.getProfile()) + "]");
        lines.add("发生时间: " + DateUtils.standardFormatMillis(timestamp));
        lines.add("主机: " + StringUtils.defaultString(payload.getHost()));
        lines.add("【设备信息】");
        lines.add("是否网关转发: " + Objects.toString(payload.getIsGatewayDispatch(), ""));
        lines.add("imei: " + StringUtils.defaultString(payload.getImei()));
        lines.add("uid: " + StringUtils.defaultString(payload.getUid()));
        lines.add("os: " + StringUtils.defaultString(payload.getOs()));
        lines.add("【接口信息】");
        lines.add("url: " + StringUtils.defaultString(payload.getUrl()));
        lines.add("【异常详情】");
        lines.add(StringUtils.defaultString(payload.getErrorMessage()));

        String appKey = StringUtils.defaultIfBlank(payload.getApplicationName(), "unknown");
        String dedupTarget;
        if (StringUtils.isNotBlank(payload.getErrorCode())) {
            dedupTarget = payload.getErrorCode();
        } else if (StringUtils.isNotBlank(payload.getErrorMessage())) {
            dedupTarget = "msg:" + sha256Hex16(payload.getErrorMessage());
        } else {
            dedupTarget = "unknown";
        }
        return AlarmMessage.builder()
                .title("代码异常告警")
                .scene(AlarmScene.CODE_EXCEPTION)
                .level(AlarmLevel.CRITICAL)
                .routeKey(payload.getApplicationName())
                .lines(lines)
                .atAll(true)
                .dedupKey("exception:" + appKey + ":" + dedupTarget)
                .build();
    }

    static String sha256Hex16(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }
}
