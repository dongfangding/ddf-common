package com.ddf.boot.common.alarm.channel;

import java.time.Duration;

/**
 * 告警静默窗口控制策略（跨渠道防风暴 seam），接入方可注册自定义实现替换默认 Redis 实现。
 *
 * @author snowball
 * @version 1.0
 */
public interface AlarmFrequencyControl {

    /**
     * 尝试获取本次告警的发送许可（在静默窗口内返回 {@code false}）。
     *
     * @param alarmKey      去重键
     * @param silenceWindow 静默窗口时长
     * @return 允许发送返回 {@code true}，命中静默返回 {@code false}
     */
    boolean tryAcquire(String alarmKey, Duration silenceWindow);
}
