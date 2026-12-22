package com.ddf.boot.common.alarm.enums;

/**
 * 告警场景，决定告警渠道将消息路由至哪组接收端配置。
 *
 * @author snowball
 * @version 1.0
 */
public enum AlarmScene {

    /**
     * 代码异常与错误日志类告警
     */
    CODE_EXCEPTION,

    /**
     * 业务资源与巡检类告警（如分表扫描）
     */
    BIZ_RESOURCE
}
