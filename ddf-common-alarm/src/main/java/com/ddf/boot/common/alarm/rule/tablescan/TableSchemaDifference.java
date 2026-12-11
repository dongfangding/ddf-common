package com.ddf.boot.common.alarm.rule.tablescan;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.Value;

/**
 * 当月表和下月表的字段结构差异。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Value
public class TableSchemaDifference {

    /**
     * 下月表缺失的字段（当月表有、下月表没有）
     */
    List<TableColumnDefinition> missingColumns;

    /**
     * 下月表多余的字段（下月表有、当月表没有）
     */
    List<TableColumnDefinition> extraColumns;

    /**
     * 两侧同名但定义不一致的字段
     */
    List<TableColumnDifference> changedColumns;

    /**
     * 按字段名比较两表结构，产出三类差异：当月有而下月无（缺失）、当月无而下月有（多余）、同名但定义不同。
     */
    public static TableSchemaDifference compare(List<TableColumnDefinition> current,
            List<TableColumnDefinition> next) {
        Map<String, TableColumnDefinition> currentByName = indexByName(current);
        Map<String, TableColumnDefinition> nextByName = indexByName(next);

        List<TableColumnDefinition> missing = currentByName.entrySet().stream()
                .filter(entry -> !nextByName.containsKey(entry.getKey()))
                .map(Map.Entry::getValue)
                .toList();
        List<TableColumnDefinition> extra = nextByName.entrySet().stream()
                .filter(entry -> !currentByName.containsKey(entry.getKey()))
                .map(Map.Entry::getValue)
                .toList();
        List<TableColumnDifference> changed = currentByName.entrySet().stream()
                .filter(entry -> nextByName.containsKey(entry.getKey()))
                .filter(entry -> !entry.getValue().equals(nextByName.get(entry.getKey())))
                .map(entry -> new TableColumnDifference(entry.getValue().getName(), entry.getValue(),
                        nextByName.get(entry.getKey())))
                .toList();
        return new TableSchemaDifference(missing, extra, changed);
    }

    public boolean hasDifference() {
        return !missingColumns.isEmpty() || !extraColumns.isEmpty() || !changedColumns.isEmpty();
    }

    /**
     * 按小写字段名建立索引，重复字段名视为数据异常直接拒绝，避免静默丢失字段。
     */
    private static Map<String, TableColumnDefinition> indexByName(List<TableColumnDefinition> columns) {
        Map<String, TableColumnDefinition> result = new LinkedHashMap<>();
        for (TableColumnDefinition column : columns) {
            String key = column.getName().toLowerCase(Locale.ROOT);
            if (result.putIfAbsent(key, column) != null) {
                throw new IllegalArgumentException("Duplicate column name: " + column.getName());
            }
        }
        return result;
    }
}
