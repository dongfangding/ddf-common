package com.ddf.boot.common.alarm.rule.tablescan;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TableScanTest {

    @Test
    void readsComparableColumnMetadata() throws SQLException {
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        ResultSet rs = columnResultSet("order_202607", "amount", Types.DECIMAL, "DECIMAL", 12, 2,
                DatabaseMetaData.columnNoNulls, "0.00", "NO");
        when(metaData.getColumns("biz", null, "order_202607", null)).thenReturn(rs);

        List<TableColumnDefinition> columns = TableScan.readColumns(metaData, "biz", "order_202607");

        assertThat(columns).containsExactly(
                new TableColumnDefinition("amount", Types.DECIMAL, "DECIMAL", 12, 2, false, "0.00", false));
        verify(rs).close();
    }

    @Test
    void notifiesWhenExistingNextMonthTableHasDifferentColumns() throws SQLException {
        TableNotify notify = mock(TableNotify.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(connection.getMetaData()).thenReturn(metaData);
        when(dataSource.getConnection()).thenReturn(connection);
        TableScan scan = new TableScan(mock(Environment.class), Optional.empty(), Optional.of(notify),
                Optional.of(dataSource));
        ResultSet currentColumns = columnResultSet("history_202607", "id", Types.BIGINT, "BIGINT", 20, 0,
                DatabaseMetaData.columnNoNulls, null, "YES");
        ResultSet nextColumns = columnResultSet("history_202608", "id", Types.BIGINT, "BIGINT", 20, 0,
                DatabaseMetaData.columnNoNulls, null, "NO");
        when(metaData.getColumns("biz", null, "history_202607", null)).thenReturn(currentColumns);
        when(metaData.getColumns("biz", null, "history_202608", null)).thenReturn(nextColumns);

        scan.scanExistingTableSchemas("jdbc:mysql://db/biz", "biz", Set.of("history_202607", "history_202608"),
                "_202607", "_202608");

        // 全部差异表合并为一条通知下发
        verify(notify).notifySchemaMismatch(argThat(infos -> infos.size() == 1 && infos.get(0)
                .getLeftTableName()
                .equals("history_202607") && infos.get(0).getRightTableName().equals("history_202608") && infos.get(0)
                .getDifference()
                .hasDifference()));
    }

    @Test
    void notifiesWhenBaseTableDiffersFromCurrentMonthTable() throws SQLException {
        TableNotify notify = mock(TableNotify.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(connection.getMetaData()).thenReturn(metaData);
        when(dataSource.getConnection()).thenReturn(connection);
        TableScan scan = new TableScan(mock(Environment.class), Optional.empty(), Optional.of(notify),
                Optional.of(dataSource));
        // 基础表 id 长度与当月分表不同；当月与下月结构一致，只有基础表一条差异告警
        ResultSet baseColumns = columnResultSet("history", "id", Types.BIGINT, "BIGINT", 20, 0,
                DatabaseMetaData.columnNoNulls, null, "YES");
        // history_202607 会被读两次（基础表对比、下月对比），每次返回独立的 ResultSet
        ResultSet currentColumnsForBase = columnResultSet("history_202607", "id", Types.BIGINT, "BIGINT", 19, 0,
                DatabaseMetaData.columnNoNulls, null, "YES");
        ResultSet currentColumnsForNext = columnResultSet("history_202607", "id", Types.BIGINT, "BIGINT", 19, 0,
                DatabaseMetaData.columnNoNulls, null, "YES");
        ResultSet nextColumns = columnResultSet("history_202608", "id", Types.BIGINT, "BIGINT", 19, 0,
                DatabaseMetaData.columnNoNulls, null, "YES");
        when(metaData.getColumns("biz", null, "history", null)).thenReturn(baseColumns);
        when(metaData.getColumns("biz", null, "history_202607", null)).thenReturn(currentColumnsForBase,
                currentColumnsForNext);
        when(metaData.getColumns("biz", null, "history_202608", null)).thenReturn(nextColumns);

        scan.scanExistingTableSchemas("jdbc:mysql://db/biz", "biz",
                Set.of("history", "history_202607", "history_202608"), "_202607", "_202608");

        verify(notify).notifySchemaMismatch(argThat(infos -> infos.size() == 1 && infos.get(0)
                .getLeftTableName()
                .equals("history") && infos.get(0).getRightTableName().equals("history_202607") && infos.get(0)
                .getDifference()
                .hasDifference()));
    }

    @Test
    void continuesAfterOneTableMetadataReadFails() throws SQLException {
        TableNotify notify = mock(TableNotify.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(connection.getMetaData()).thenReturn(metaData);
        when(dataSource.getConnection()).thenReturn(connection);
        TableScan scan = new TableScan(mock(Environment.class), Optional.empty(), Optional.of(notify),
                Optional.of(dataSource));
        when(metaData.getColumns("biz", null, "broken_202607", null)).thenThrow(new SQLException("broken"));
        ResultSet currentColumns = columnResultSet("history_202607", "id", Types.BIGINT, "BIGINT", 20, 0,
                DatabaseMetaData.columnNoNulls, null, "YES");
        ResultSet nextColumns = columnResultSet("history_202608", "id", Types.BIGINT, "BIGINT", 20, 0,
                DatabaseMetaData.columnNoNulls, null, "NO");
        when(metaData.getColumns("biz", null, "history_202607", null)).thenReturn(currentColumns);
        when(metaData.getColumns("biz", null, "history_202608", null)).thenReturn(nextColumns);

        scan.scanExistingTableSchemas("jdbc:mysql://db/biz", "biz",
                Set.of("broken_202607", "broken_202608", "history_202607", "history_202608"), "_202607", "_202608");

        verify(notify).notifySchemaMismatch(argThat(infos -> infos.size() == 1 && infos.get(0)
                .getLeftTableName()
                .equals("history_202607")));
    }

    private ResultSet columnResultSet(String tableName, String name, int jdbcType, String typeName, int size, int scale,
            int nullable, String defaultValue, String autoIncrement) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, false);
        when(rs.getString("TABLE_NAME")).thenReturn(tableName);
        when(rs.getString("COLUMN_NAME")).thenReturn(name);
        when(rs.getInt("DATA_TYPE")).thenReturn(jdbcType);
        when(rs.getString("TYPE_NAME")).thenReturn(typeName);
        when(rs.getInt("COLUMN_SIZE")).thenReturn(size);
        when(rs.getInt("DECIMAL_DIGITS")).thenReturn(scale);
        when(rs.getInt("NULLABLE")).thenReturn(nullable);
        when(rs.getString("COLUMN_DEF")).thenReturn(defaultValue);
        when(rs.getString("IS_AUTOINCREMENT")).thenReturn(autoIncrement);
        return rs;
    }
}
