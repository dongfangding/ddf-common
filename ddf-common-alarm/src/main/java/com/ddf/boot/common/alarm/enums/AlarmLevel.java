package com.ddf.boot.common.alarm.enums;

/**
 * 平台无关的告警级别，各告警渠道按自身能力映射视觉样式。
 *
 * @author snowball
 * @version 1.0
 */
public enum AlarmLevel {

    /**
     * 信息：例行通知或正常变更回报
     */
    INFO,

    /**
     * 警告：需要关注的阈值或漂移类告警
     */
    WARNING,

    /**
     * 严重：需要立即介入的异常类告警
     */
    CRITICAL
}
