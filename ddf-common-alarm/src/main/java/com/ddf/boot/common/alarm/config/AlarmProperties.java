package com.ddf.boot.common.alarm.config;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 告警分发与日志错误告警通用配置。
 *
 * @author snowball
 * @version 1.0
 */
@Data
@ConfigurationProperties(prefix = "customizer.infra.alarm")
public class AlarmProperties {

    /**
     * 默认静默窗口时长（同一去重键在窗口内只发一次）
     */
    private Duration silenceDuration = Duration.ofMinutes(5);

    /**
     * 是否开启 Log4j2 ERROR 日志事件告警
     */
    private boolean logErrorEnabled = true;

    /**
     * 日志错误告警的默认静默窗口时长（按 loggerName 去重）
     */
    private Duration logErrorSilenceDuration = Duration.ofSeconds(60);

    /**
     * 业务资源告警（如分表巡检）可选映射编码，用于复用各渠道 mappingException 配置；为空时使用默认 bizResource 配置
     */
    private String bizResourceMappingCode;
}
