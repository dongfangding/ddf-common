package com.ddf.boot.common.alarm.rule.tablescan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

class TableSchemaDifferenceTest {

    @Test
    void ignoresColumnOrder() {
        var id = column("id", Types.BIGINT, "BIGINT", 20, 0, false, null, true);
        var name = column("name", Types.VARCHAR, "VARCHAR", 64, 0, true, null, false);

        TableSchemaDifference result = TableSchemaDifference.compare(List.of(id, name), List.of(name, id));

        assertThat(result.hasDifference()).isFalse();
    }

    @Test
    void reportsMissingExtraAndChangedColumns() {
        var current = List.of(
                column("id", Types.BIGINT, "BIGINT", 20, 0, false, null, true),
                column("nickname", Types.VARCHAR, "VARCHAR", 64, 0, true, null, false));
        var next = List.of(
                column("id", Types.BIGINT, "BIGINT", 20, 0, false, null, false),
                column("legacy", Types.INTEGER, "INT", 11, 0, true, "0", false));

        TableSchemaDifference result = TableSchemaDifference.compare(current, next);

        assertThat(result.getMissingColumns()).extracting(TableColumnDefinition::getName)
                .containsExactly("nickname");
        assertThat(result.getExtraColumns()).extracting(TableColumnDefinition::getName)
                .containsExactly("legacy");
        assertThat(result.getChangedColumns()).extracting(TableColumnDifference::getName)
                .containsExactly("id");
    }

    @Test
    void preservesEmptyStringDefaultValue() {
        var current = column("name", Types.VARCHAR, "varchar", 64, 0, false, "", false);
        var next = column("name", Types.VARCHAR, "VARCHAR", 64, 0, false, null, false);

        assertThat(TableSchemaDifference.compare(List.of(current), List.of(next)).hasDifference()).isTrue();
    }

    @Test
    void comparesEverySupportedColumnAttribute() {
        var base = column("amount", Types.DECIMAL, "DECIMAL", 12, 2, false, "0.00", false);
        var variants = List.of(
                column("amount", Types.NUMERIC, "DECIMAL", 12, 2, false, "0.00", false),
                column("amount", Types.DECIMAL, "NUMERIC", 12, 2, false, "0.00", false),
                column("amount", Types.DECIMAL, "DECIMAL", 10, 2, false, "0.00", false),
                column("amount", Types.DECIMAL, "DECIMAL", 12, 3, false, "0.00", false),
                column("amount", Types.DECIMAL, "DECIMAL", 12, 2, true, "0.00", false),
                column("amount", Types.DECIMAL, "DECIMAL", 12, 2, false, "1.00", false),
                column("amount", Types.DECIMAL, "DECIMAL", 12, 2, false, "0.00", true));

        assertThat(variants).allSatisfy(variant -> assertThat(
                TableSchemaDifference.compare(List.of(base), List.of(variant)).getChangedColumns())
                .hasSize(1));
    }

    @Test
    void rejectsDuplicateColumnNames() {
        var id = column("id", Types.BIGINT, "BIGINT", 20, 0, false, null, true);

        assertThatThrownBy(() -> TableSchemaDifference.compare(List.of(id, id), List.of(id)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id");
    }

    private TableColumnDefinition column(String name, int jdbcType, String typeName, int size, int scale,
            boolean nullable, String defaultValue, boolean autoIncrement) {
        return new TableColumnDefinition(name, jdbcType, typeName, size, scale, nullable, defaultValue, autoIncrement);
    }
}
