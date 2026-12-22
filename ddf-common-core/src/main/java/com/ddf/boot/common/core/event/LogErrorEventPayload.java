package com.ddf.boot.common.core.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 日志 ERROR 级别事件载体，用于日志模块向告警等下游模块单向解耦传递错误上下文。
 *
 * @author snowball
 * @version 1.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LogErrorEventPayload {

    /**
     * 当前应用名称
     */
    private String applicationName;

    /**
     * 当前主机地址
     */
    private String host;

    /**
     * Logger 名称
     */
    private String loggerName;

    /**
     * 格式化后的日志消息
     */
    private String formattedMessage;

    /**
     * 异常堆栈信息（无异常时为空串）
     */
    private String stackTrace;

    /**
     * 日志发生时间（秒级时间戳）
     */
    private long epochSeconds;
}
