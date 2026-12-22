package com.ddf.boot.common.alarm.channel;

/**
 * 告警渠道周期配额控制 seam（例如钉钉机器人的每日发送总量上限），与跨渠道静默窗口正交。
 *
 * @author snowball
 * @version 1.0
 */
public interface ChannelQuotaControl {

    /**
     * 尝试占用指定配额维度的当日发送额度。
     *
     * @param quotaKey   配额维度标识（例如 {@code dingtalk:CODE_EXCEPTION}）
     * @param dailyLimit 每日上限（小于等于 0 视为不限制）
     * @return 允许发送返回 {@code true}，超额返回 {@code false}
     */
    boolean tryAcquireDailyQuota(String quotaKey, int dailyLimit);
}
