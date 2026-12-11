package com.ddf.boot.common.alarm.rule.tablescan;

import java.util.List;

/**
 * <p>description</p >
 *
 * @author rebot
 * @version 1.0
 * @since 2024/06/04 11:30
 */
public interface TableNotify {

    /**
     * 通知不存在的表名
     *
     * @param info 通知信息
     */
    void notifyNotExistTables(TableNotExistNotifyInfo info);

    /**
     * 通知自动建表情况
     *
     * @param info 通知信息
     */
    void notifyAuthCreateTable(TableAutoCreateNotifyInfo info);

    /**
     * 表结构不一致告警。
     * <p>
     * 一次扫描产生的全部差异表合并为一条通知下发，避免逐表发送撞上机器人限流。
     *
     * @param infos 表结构差异信息列表
     */
    void notifySchemaMismatch(List<TableSchemaMismatchNotifyInfo> infos);
}
