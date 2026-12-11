package com.ddf.boot.common.alarm.rule.tablescan;

import lombok.Value;

/**
 * 同名字段在当月表和下月表中的定义差异。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Value
public class TableColumnDifference {

    /**
     * 字段名（两侧同名，仅定义不同才会产生该差异）
     */
    String name;

    /**
     * 当月表的字段定义
     */
    TableColumnDefinition currentDefinition;

    /**
     * 下月表的字段定义
     */
    TableColumnDefinition nextDefinition;
}
