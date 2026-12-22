package com.ddf.common.ids.service.service.impl.segment.dao.impl;

import com.ddf.common.ids.service.service.impl.segment.model.LeafAlloc;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link IDAllocDaoImpl} MyBatis Mapper 参数绑定回归测试。
 */
class IDAllocDaoImplTest {

    @Test
    void updateMaxIdByCustomStepAndGetLeafAllocShouldBindNamedParamViaMapper() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        PreparedStatement updateStmt = mock(PreparedStatement.class);
        PreparedStatement selectStmt = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        ResultSetMetaData metaData = mock(ResultSetMetaData.class);

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.trim().toUpperCase().startsWith("UPDATE")) {
                return updateStmt;
            }
            return selectStmt;
        });
        when(updateStmt.execute()).thenReturn(false);
        when(updateStmt.getUpdateCount()).thenReturn(1);

        when(selectStmt.execute()).thenReturn(true);
        when(selectStmt.getResultSet()).thenReturn(resultSet);
        when(resultSet.getMetaData()).thenReturn(metaData);
        when(metaData.getColumnCount()).thenReturn(4);
        when(metaData.getColumnLabel(1)).thenReturn("biz_tag");
        when(metaData.getColumnLabel(2)).thenReturn("max_id");
        when(metaData.getColumnLabel(3)).thenReturn("step");
        when(metaData.getColumnLabel(4)).thenReturn("fill_Length");
        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getString("biz_tag")).thenReturn("order");
        when(resultSet.getLong("max_id")).thenReturn(2200L);
        when(resultSet.getInt("step")).thenReturn(100);
        when(resultSet.getInt("fill_Length")).thenReturn(8);

        IDAllocDaoImpl dao = new IDAllocDaoImpl(dataSource);
        LeafAlloc param = new LeafAlloc();
        param.setKey("order");
        param.setStep(200);

        LeafAlloc result = dao.updateMaxIdByCustomStepAndGetLeafAlloc(param);

        assertThat(result).isNotNull();
        assertThat(result.getKey()).isEqualTo("order");
        assertThat(result.getMaxId()).isEqualTo(2200L);
        assertThat(result.getStep()).isEqualTo(100);
        assertThat(result.getFillLength()).isEqualTo(8);
        verify(updateStmt).setInt(1, 200);
        verify(updateStmt).setString(2, "order");
        verify(selectStmt).setString(1, "order");
        verify(connection).commit();
    }

    @Test
    void allOtherDaoMethodsShouldUseTypedMapper() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        PreparedStatement tagsStmt = mock(PreparedStatement.class);
        ResultSet tagsRs = mock(ResultSet.class);
        ResultSetMetaData tagsMeta = mock(ResultSetMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(tagsStmt);
        when(tagsStmt.execute()).thenReturn(true);
        when(tagsStmt.getResultSet()).thenReturn(tagsRs);
        when(tagsRs.getMetaData()).thenReturn(tagsMeta);
        when(tagsMeta.getColumnCount()).thenReturn(1);
        when(tagsMeta.getColumnLabel(1)).thenReturn("biz_tag");
        when(tagsRs.next()).thenReturn(true, true, false);
        when(tagsRs.getString("biz_tag")).thenReturn("order", "pay");

        IDAllocDaoImpl dao = new IDAllocDaoImpl(dataSource);
        List<String> tags = dao.getAllTags();
        assertThat(tags).containsExactly("order", "pay");

        // updateMaxIdAndGetLeafAlloc
        PreparedStatement updateStmt = mock(PreparedStatement.class);
        PreparedStatement selectStmt = mock(PreparedStatement.class);
        ResultSet allocRs = mock(ResultSet.class);
        ResultSetMetaData allocMeta = mock(ResultSetMetaData.class);
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            return sql.trim().toUpperCase().startsWith("UPDATE") ? updateStmt : selectStmt;
        });
        when(updateStmt.execute()).thenReturn(false);
        when(updateStmt.getUpdateCount()).thenReturn(1);
        when(selectStmt.execute()).thenReturn(true);
        when(selectStmt.getResultSet()).thenReturn(allocRs);
        when(allocRs.getMetaData()).thenReturn(allocMeta);
        when(allocMeta.getColumnCount()).thenReturn(4);
        when(allocMeta.getColumnLabel(1)).thenReturn("biz_tag");
        when(allocMeta.getColumnLabel(2)).thenReturn("max_id");
        when(allocMeta.getColumnLabel(3)).thenReturn("step");
        when(allocMeta.getColumnLabel(4)).thenReturn("fill_Length");
        when(allocRs.next()).thenReturn(true, false);
        when(allocRs.getString("biz_tag")).thenReturn("order");
        when(allocRs.getLong("max_id")).thenReturn(1000L);
        when(allocRs.getInt("step")).thenReturn(100);
        when(allocRs.getInt("fill_Length")).thenReturn(6);

        LeafAlloc updated = dao.updateMaxIdAndGetLeafAlloc("order");
        assertThat(updated.getKey()).isEqualTo("order");
        assertThat(updated.getMaxId()).isEqualTo(1000L);
        verify(updateStmt).setString(1, "order");
        verify(selectStmt).setString(1, "order");

        // getAllLeafAllocs
        ResultSet allRs = mock(ResultSet.class);
        ResultSetMetaData allMeta = mock(ResultSetMetaData.class);
        PreparedStatement allStmt = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(allStmt);
        when(allStmt.execute()).thenReturn(true);
        when(allStmt.getResultSet()).thenReturn(allRs);
        when(allRs.getMetaData()).thenReturn(allMeta);
        when(allMeta.getColumnCount()).thenReturn(5);
        when(allMeta.getColumnLabel(1)).thenReturn("biz_tag");
        when(allMeta.getColumnLabel(2)).thenReturn("max_id");
        when(allMeta.getColumnLabel(3)).thenReturn("step");
        when(allMeta.getColumnLabel(4)).thenReturn("fill_Length");
        when(allMeta.getColumnLabel(5)).thenReturn("update_time");
        when(allRs.next()).thenReturn(true, false);
        when(allRs.getString("biz_tag")).thenReturn("pay");
        when(allRs.getLong("max_id")).thenReturn(500L);
        when(allRs.getInt("step")).thenReturn(50);
        when(allRs.getInt("fill_Length")).thenReturn(4);
        when(allRs.getString("update_time")).thenReturn("2026-01-01 00:00:00");

        List<LeafAlloc> allocs = dao.getAllLeafAllocs();
        assertThat(allocs).hasSize(1);
        assertThat(allocs.get(0).getKey()).isEqualTo("pay");
    }
}
