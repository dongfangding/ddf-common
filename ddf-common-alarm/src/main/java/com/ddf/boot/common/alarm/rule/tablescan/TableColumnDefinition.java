package com.ddf.boot.common.alarm.rule.tablescan;

import java.util.Locale;
import lombok.Value;

/**
 * 参与月分表结构比较的字段定义，不包含注释和字段顺序。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Value
public class TableColumnDefinition {

    /**
     * 字段名（比较时按小写匹配，忽略大小写差异）
     */
    String name;

    /**
     * JDBC 类型码，取自 {@link java.sql.Types}
     */
    int jdbcType;

    /**
     * 数据库类型名（已统一转大写，如 VARCHAR / DECIMAL）
     */
    String typeName;

    /**
     * 字段长度（VARCHAR 的字符数、DECIMAL 的总位数等）
     */
    int size;

    /**
     * 小数位数，非数值类型为 0
     */
    int scale;

    /**
     * 是否允许为 NULL
     */
    boolean nullable;

    /**
     * 默认值（已去除首尾空白，未设置默认值为 null）
     */
    String defaultValue;

    /**
     * 是否自增
     */
    boolean autoIncrement;

    public TableColumnDefinition(String name, int jdbcType, String typeName, int size, int scale, boolean nullable,
            String defaultValue, boolean autoIncrement) {
        this.name = name;
        this.jdbcType = jdbcType;
        this.typeName = typeName == null ? null : typeName.toUpperCase(Locale.ROOT);
        this.size = size;
        this.scale = scale;
        this.nullable = nullable;
        this.defaultValue = defaultValue == null ? null : defaultValue.trim();
        this.autoIncrement = autoIncrement;
    }

    /**
     * 生成人类可读的字段定义摘要，格式：TYPE(size,scale) NULL|NOT NULL [DEFAULT x] [AUTO_INCREMENT]。
     */
    public String summary() {
        StringBuilder result = new StringBuilder(typeName == null ? "UNKNOWN" : typeName);
        if (size > 0) {
            result.append('(').append(size);
            if (scale > 0) {
                result.append(',').append(scale);
            }
            result.append(')');
        }
        result.append(nullable ? " NULL" : " NOT NULL");
        if (defaultValue != null) {
            result.append(" DEFAULT ").append(defaultValue.isEmpty() ? "''" : defaultValue);
        }
        if (autoIncrement) {
            result.append(" AUTO_INCREMENT");
        }
        return result.toString();
    }
}
