package com.ddf.boot.common.alarm.rule.tablescan;

import lombok.Data;

/**
 * 月分表字段结构不一致通知。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Data
public class TableSchemaMismatchNotifyInfo {

    /**
     * 数据库连接串（通知中会去掉查询参数后再展示）
     */
    private String url;

    /**
     * 数据库名
     */
    private String database;

    /**
     * 当月分表名
     */
    private String currentMonthTableName;

    /**
     * 下月分表名
     */
    private String nextMonthTableName;

    /**
     * 两侧字段结构差异
     */
    private TableSchemaDifference difference;
}
