package com.ddf.boot.common.alarm.rule.tablescan;

import lombok.Data;

/**
 * 分表字段结构不一致通知。
 * <p>
 * 左侧表始终为基准侧：基础表（不带月份后缀）与当月分表比较时左侧为基础表，
 * 当月分表与下月分表比较时左侧为当月分表。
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
     * 基准侧表名（基础表或当月分表）
     */
    private String leftTableName;

    /**
     * 对比侧表名（当月分表或下月分表）
     */
    private String rightTableName;

    /**
     * 两侧字段结构差异
     */
    private TableSchemaDifference difference;
}
