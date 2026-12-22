package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;

/**
 * 告警渠道策略接口，接入方注册自定义渠道 Bean 即可被 {@link com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher} 聚合分发。
 *
 * @author snowball
 * @version 1.0
 */
public interface AlarmChannel {

    /**
     * 渠道类型标识，如 {@code "dingtalk"} / {@code "lark"}
     */
    String getChannelType();

    /**
     * 指定告警场景与路由键下该渠道是否启用。
     *
     * @param scene    告警场景
     * @param routeKey 可选路由键（CODE_EXCEPTION 场景为空时默认回退为应用名；BIZ_RESOURCE 场景为空时不回退应用名，直接使用默认 bizResource 配置）
     * @return 是否启用
     */
    boolean isEnabled(AlarmScene scene, String routeKey);

    /**
     * 渲染并投递结构化告警消息；网络或平台错误应抛出异常交由告警分发器统一隔离。
     *
     * @param message 结构化告警消息
     */
    void send(AlarmMessage message);
}
