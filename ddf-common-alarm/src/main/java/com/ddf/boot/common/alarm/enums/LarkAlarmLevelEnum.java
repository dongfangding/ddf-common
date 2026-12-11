package com.ddf.boot.common.alarm.enums;

/**
 * Lark 告警卡片级别，映射卡片 header 模板颜色。
 *
 * @author Snowball
 * @since 2026/12/11
 */
public enum LarkAlarmLevelEnum {

    /**
     * 信息：例行报表等普通推送
     */
    INFO("turquoise"),

    /**
     * 警告：需要关注的阈值类告警
     */
    WARNING("orange"),

    /**
     * 严重：需要立即介入的异常类告警
     */
    CRITICAL("red");

    /**
     * Lark 卡片 header 模板颜色
     */
    private final String template;

    LarkAlarmLevelEnum(String template) {
        this.template = template;
    }

    public String getTemplate() {
        return template;
    }
}
