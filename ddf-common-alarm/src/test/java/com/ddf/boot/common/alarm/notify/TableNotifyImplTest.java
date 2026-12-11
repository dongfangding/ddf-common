package com.ddf.boot.common.alarm.notify;

import static org.assertj.core.api.Assertions.assertThat;

import com.ddf.boot.common.alarm.model.LarkTag;
import com.ddf.boot.common.alarm.rule.tablescan.TableAutoCreateNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableColumnDefinition;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotExistNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaDifference;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaMismatchNotifyInfo;
import java.sql.Types;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class TableNotifyImplTest {

    @Test
    void autoCreateLarkContentUsesConnectionAndCurrentTableFromCorrectFields() {
        TableAutoCreateNotifyInfo info = new TableAutoCreateNotifyInfo();
        info.setUrl("jdbc:mysql://db/biz?useUnicode=true&characterEncoding=UTF-8&useSSL=false");
        info.setDatabase("biz");
        info.setCurrentMonthTableName("history_202607");
        info.setNextMonthTableName("history_202608");
        info.setCreateTableSql("CREATE TABLE history_202608");

        String content = flatten(TableNotifyImpl.buildAutoCreateLarkContent(info));

        assertThat(content).contains("概览:", "数据库 biz", "连接 jdbc:mysql://db/biz", "当月 history_202607",
                "下月 history_202608", "预建表语句:", "• CREATE TABLE history_202608", "建表结果: 创建成功");
        assertThat(content).doesNotContain("useUnicode=true");
    }

    @Test
    void notExistLarkContentUsesOverviewAndTableCount() {
        TableNotExistNotifyInfo info = new TableNotExistNotifyInfo();
        info.setUrl("jdbc:mysql://db/biz?useUnicode=true&characterEncoding=UTF-8&useSSL=false");
        info.setDatabase("biz");
        info.setNextMonthNotExistTables(List.of("t_a", "t_b"));

        String content = flatten(TableNotifyImpl.buildNotExistLarkContent(info));

        assertThat(content).contains("概览:", "数据库 biz", "连接 jdbc:mysql://db/biz", "下月待检查表 2 个",
                "下月不存在的表列表(2):", "• t_a", "• t_b");
        assertThat(content).doesNotContain("useUnicode=true");
    }

    @Test
    void schemaMismatchContentContainsConnectionTablesAndAllDifferenceKinds() {
        TableSchemaMismatchNotifyInfo info = mismatchInfo();

        String markdown = TableNotifyImpl.buildSchemaMismatchMarkdown(List.of(info));
        String interactive = String.valueOf(TableNotifyImpl.buildSchemaMismatchCard(List.of(info)));

        assertThat(markdown).contains("biz", "jdbc:mysql://db/biz", "history_202607", "history_202608",
                "下月缺失字段", "nickname", "下月多余字段", "legacy", "定义不一致字段", "amount",
                "DECIMAL(12,2)", "DECIMAL(10,2)");
        assertThat(interactive).contains("月分表结构不一致", "orange", "fields", "缺失字段(1)", "多余字段(1)",
                "定义不一致字段(1)");
    }

    private TableSchemaMismatchNotifyInfo mismatchInfo() {
        TableColumnDefinition nickname = column("nickname", Types.VARCHAR, "VARCHAR", 64, 0);
        TableColumnDefinition legacy = column("legacy", Types.INTEGER, "INT", 11, 0);
        TableColumnDefinition currentAmount = column("amount", Types.DECIMAL, "DECIMAL", 12, 2);
        TableColumnDefinition nextAmount = column("amount", Types.DECIMAL, "DECIMAL", 10, 2);
        TableSchemaMismatchNotifyInfo info = new TableSchemaMismatchNotifyInfo();
        info.setUrl("jdbc:mysql://db/biz");
        info.setDatabase("biz");
        info.setCurrentMonthTableName("history_202607");
        info.setNextMonthTableName("history_202608");
        info.setDifference(TableSchemaDifference.compare(
                List.of(nickname, currentAmount), List.of(legacy, nextAmount)));
        return info;
    }

    private TableColumnDefinition column(String name, int jdbcType, String typeName, int size, int scale) {
        return new TableColumnDefinition(name, jdbcType, typeName, size, scale, false, null, false);
    }

    private String flatten(List<List<LarkTag>> content) {
        return content.stream().flatMap(List::stream).map(LarkTag::getText).collect(Collectors.joining("\n"));
    }
}
