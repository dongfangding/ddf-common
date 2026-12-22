package com.ddf.boot.common.alarm.notify;

import com.ddf.boot.common.alarm.channel.AlarmChannel;
import com.ddf.boot.common.alarm.channel.DingTalkAlarmChannel;
import com.ddf.boot.common.alarm.channel.LarkAlarmChannel;
import com.ddf.boot.common.alarm.config.AlarmProperties;
import com.ddf.boot.common.alarm.config.DingTalkProperties;
import com.ddf.boot.common.alarm.config.LarkProperties;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.alarm.rule.tablescan.TableAutoCreateNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableColumnDefinition;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotExistNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaDifference;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaMismatchNotifyInfo;
import com.ddf.boot.common.api.util.JsonUtil;
import com.dingtalk.api.request.OapiRobotSendRequest;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link TableNotifyImpl} 端到端行为测试：经由 {@link AlarmDispatcher} 扇出至钉钉、Lark 与业务自定义渠道，
 * 验证连接压缩、字段差异、表数截断及平台渲染结果。
 */
class TableNotifyImplTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

    @Test
    void autoCreateShouldDeliverToAllBizChannelsWithCompactedUrl() {
        Harness harness = new Harness();
        TableAutoCreateNotifyInfo info = new TableAutoCreateNotifyInfo();
        info.setUrl("jdbc:mysql://db/biz?useUnicode=true&characterEncoding=UTF-8&useSSL=false");
        info.setDatabase("biz");
        info.setCurrentMonthTableName("history_202607");
        info.setNextMonthTableName("history_202608");
        info.setCreateTableSql("CREATE TABLE history_202608");

        harness.tableNotify.notifyAuthCreateTable(info);

        assertThat(harness.dingTalkRequests).hasSize(1);
        assertThat(harness.larkPayloads).hasSize(1);
        assertThat(harness.customMessages).hasSize(1);

        String markdown = markdownText(harness.dingTalkRequests.get(0));
        assertThat(markdown).contains("数据库: biz", "所属连接: jdbc:mysql://db/biz",
                "当月表名: history_202607", "下月表名: history_202608",
                "CREATE TABLE history_202608", "创建成功");
        assertThat(markdown).doesNotContain("useUnicode=true");

        String lark = String.valueOf(harness.larkPayloads.get(0));
        assertThat(lark).contains("interactive", "turquoise", "history_202607", "history_202608", "创建成功");
        assertThat(lark).doesNotContain("useUnicode=true");
    }

    @Test
    void notExistTablesShouldDeliverOverviewAndTableList() {
        Harness harness = new Harness();
        TableNotExistNotifyInfo info = new TableNotExistNotifyInfo();
        info.setUrl("jdbc:mysql://db/biz?useUnicode=true&characterEncoding=UTF-8&useSSL=false");
        info.setDatabase("biz");
        info.setNextMonthNotExistTables(List.of("t_a", "t_b"));

        harness.tableNotify.notifyNotExistTables(info);

        assertThat(harness.dingTalkRequests).hasSize(1);
        assertThat(harness.larkPayloads).hasSize(1);
        assertThat(harness.customMessages).hasSize(1);

        String markdown = markdownText(harness.dingTalkRequests.get(0));
        assertThat(markdown).contains("数据库: biz", "所属连接: jdbc:mysql://db/biz",
                "下月待检查表: 2 个", "下月不存在的表列表(2)", "t_a", "t_b");
        assertThat(markdown).doesNotContain("useUnicode=true");
    }

    @Test
    void schemaMismatchShouldDeliverStructuredDifferencesAndOrangeCard() {
        Harness harness = new Harness();
        TableSchemaMismatchNotifyInfo info = mismatchInfo("history_202607", "history_202608");

        harness.tableNotify.notifySchemaMismatch(List.of(info));

        assertThat(harness.dingTalkRequests).hasSize(1);
        assertThat(harness.larkPayloads).hasSize(1);
        assertThat(harness.customMessages).hasSize(1);

        String markdown = markdownText(harness.dingTalkRequests.get(0));
        assertThat(markdown).contains("biz", "jdbc:mysql://db/biz", "history_202607", "history_202608",
                "缺失字段(1)", "nickname", "多余字段(1)", "legacy", "定义不一致字段(1)", "amount",
                "DECIMAL(12,2)", "DECIMAL(10,2)");

        String interactive = String.valueOf(harness.larkPayloads.get(0));
        assertThat(interactive).contains("月分表结构不一致", "orange", "fields",
                "缺失字段(1)", "多余字段(1)", "定义不一致字段(1)");
    }

    @Test
    void schemaMismatchShouldTruncateExcessTablesAndSkipSilenceWindow() {
        Harness harness = new Harness();
        List<TableSchemaMismatchNotifyInfo> infos = new ArrayList<>();
        for (int i = 0; i < TableNotifyImpl.MAX_TABLES_PER_NOTIFICATION + 3; i++) {
            infos.add(mismatchInfo("t_cur_" + i, "t_next_" + i));
        }

        harness.tableNotify.notifySchemaMismatch(infos);
        harness.tableNotify.notifySchemaMismatch(infos);

        assertThat(harness.customMessages).hasSize(2);
        String markdown = markdownText(harness.dingTalkRequests.get(0));
        assertThat(markdown).contains("还有 3 张表的差异未展示");
    }

    @Test
    void shouldRouteToMappingExceptionWhenBizResourceMappingCodeConfiguredAndFallbackToBizResourceOtherwise() {
        DingTalkProperties dtProps = new DingTalkProperties();
        DingTalkProperties.Properties dtBiz = new DingTalkProperties.Properties();
        dtBiz.setEnabled(true);
        dtBiz.setAccessToken("biz-dt-token");
        dtBiz.setSecret("biz-dt-secret");
        dtProps.setBizResource(dtBiz);

        DingTalkProperties.Properties dtAppMapping = new DingTalkProperties.Properties();
        dtAppMapping.setEnabled(true);
        dtAppMapping.setAccessToken("app-map-token");
        dtAppMapping.setSecret("app-map-secret");

        DingTalkProperties.Properties dtTableMapping = new DingTalkProperties.Properties();
        dtTableMapping.setEnabled(true);
        dtTableMapping.setAccessToken("table-map-token");
        dtTableMapping.setSecret("table-map-secret");
        dtProps.setMappingException(Map.of(
                "order-app", dtAppMapping,
                "dba-tablescan", dtTableMapping
        ));

        LarkProperties larkProps = new LarkProperties();
        larkProps.setBizResource(new LarkProperties.Properties(true, "https://open.larksuite.com/biz", "biz-sec"));
        larkProps.setMappingException(Map.of(
                "order-app", new LarkProperties.Properties(true, "https://open.larksuite.com/app-map", "app-sec"),
                "dba-tablescan", new LarkProperties.Properties(true, "https://open.larksuite.com/table-map", "table-sec")
        ));

        List<String> dingTalkUrls = new ArrayList<>();
        List<String> larkUrls = new ArrayList<>();
        AlarmDispatcher dispatcher = new AlarmDispatcher(
                List.of(
                        new DingTalkAlarmChannel(dtProps, "order-app", (url, req) -> dingTalkUrls.add(url), null, FIXED_CLOCK),
                        new LarkAlarmChannel(larkProps, "order-app", (url, payload) -> larkUrls.add(url), FIXED_CLOCK)
                ),
                null,
                Runnable::run,
                Duration.ofMinutes(5));

        AlarmProperties alarmProperties = new AlarmProperties();
        TableNotifyImpl tableNotify = new TableNotifyImpl(dispatcher, alarmProperties::getBizResourceMappingCode);

        TableNotExistNotifyInfo notExist = new TableNotExistNotifyInfo();
        notExist.setUrl("jdbc:mysql://db/biz");
        notExist.setDatabase("biz");
        notExist.setNextMonthNotExistTables(List.of("t_202609"));

        // 未配置 bizResourceMappingCode 时，虽然存在 mappingException[order-app]，仍走 bizResource
        tableNotify.notifyNotExistTables(notExist);
        assertThat(dingTalkUrls).hasSize(1);
        assertThat(dingTalkUrls.get(0)).contains("access_token=biz-dt-token");
        assertThat(larkUrls).containsExactly("https://open.larksuite.com/biz");

        // 动态配置 bizResourceMappingCode 后，复用 mappingException[dba-tablescan]
        alarmProperties.setBizResourceMappingCode("dba-tablescan");
        TableAutoCreateNotifyInfo autoCreate = new TableAutoCreateNotifyInfo();
        autoCreate.setUrl("jdbc:mysql://db/biz");
        autoCreate.setDatabase("biz");
        autoCreate.setCurrentMonthTableName("t_202608");
        autoCreate.setNextMonthTableName("t_202609");
        autoCreate.setCreateTableSql("CREATE TABLE t_202609");

        tableNotify.notifyAuthCreateTable(autoCreate);
        tableNotify.notifySchemaMismatch(List.of(mismatchInfo("t_202608", "t_202609")));

        assertThat(dingTalkUrls).hasSize(3);
        assertThat(dingTalkUrls.get(1)).contains("access_token=table-map-token");
        assertThat(dingTalkUrls.get(2)).contains("access_token=table-map-token");
        assertThat(larkUrls).containsExactly(
                "https://open.larksuite.com/biz",
                "https://open.larksuite.com/table-map",
                "https://open.larksuite.com/table-map"
        );
    }

    @Test
    void shouldRejectNullDispatcherAndStripCredentialsInCompactUrl() {
        assertThatThrownBy(() -> new TableNotifyImpl(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("alarmDispatcher must not be null");
        assertThatThrownBy(() -> new TableNotifyImpl(null, () -> "code"))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("alarmDispatcher must not be null");

        assertThat(TableNotifyImpl.compactUrl("jdbc:mysql://root:secret123@db.internal:3306/biz?useSSL=false"))
                .isEqualTo("jdbc:mysql://db.internal:3306/biz");
        assertThat(TableNotifyImpl.compactUrl("jdbc:postgresql://admin:p@ssword@pg.internal:5432/app?ssl=true"))
                .isEqualTo("jdbc:postgresql://pg.internal:5432/app");
        assertThat(TableNotifyImpl.compactUrl("jdbc:mysql://db/biz@v2?useUnicode=true"))
                .isEqualTo("jdbc:mysql://db/biz@v2");
        assertThat(TableNotifyImpl.compactUrl("   ")).isEqualTo("-");
        assertThat(TableNotifyImpl.compactUrl(null)).isEqualTo("-");
    }

    private TableSchemaMismatchNotifyInfo mismatchInfo(String cur, String next) {
        TableColumnDefinition nickname = column("nickname", Types.VARCHAR, "VARCHAR", 64, 0);
        TableColumnDefinition legacy = column("legacy", Types.INTEGER, "INT", 11, 0);
        TableColumnDefinition currentAmount = column("amount", Types.DECIMAL, "DECIMAL", 12, 2);
        TableColumnDefinition nextAmount = column("amount", Types.DECIMAL, "DECIMAL", 10, 2);
        TableSchemaMismatchNotifyInfo info = new TableSchemaMismatchNotifyInfo();
        info.setUrl("jdbc:mysql://db/biz");
        info.setDatabase("biz");
        info.setCurrentMonthTableName(cur);
        info.setNextMonthTableName(next);
        info.setDifference(TableSchemaDifference.compare(
                List.of(nickname, currentAmount), List.of(legacy, nextAmount)));
        return info;
    }

    private TableColumnDefinition column(String name, int jdbcType, String typeName, int size, int scale) {
        return new TableColumnDefinition(name, jdbcType, typeName, size, scale, false, null, false);
    }

    private String markdownText(OapiRobotSendRequest req) {
        return String.valueOf(JsonUtil.toBean(req.getMarkdown(), Map.class).get("text"));
    }

    private static class Harness {
        final List<OapiRobotSendRequest> dingTalkRequests = new ArrayList<>();
        final List<Map<String, Object>> larkPayloads = new ArrayList<>();
        final List<AlarmMessage> customMessages = new ArrayList<>();
        final TableNotifyImpl tableNotify;

        Harness() {
            DingTalkProperties dtProps = new DingTalkProperties();
            DingTalkProperties.Properties dtBiz = new DingTalkProperties.Properties();
            dtBiz.setEnabled(true);
            dtBiz.setAccessToken("biz-dt-token");
            dtBiz.setSecret("biz-dt-secret");
            dtProps.setBizResource(dtBiz);

            LarkProperties larkProps = new LarkProperties();
            larkProps.setBizResource(new LarkProperties.Properties(true, "https://open.larksuite.com/biz", "biz-sec"));

            AlarmChannel dingTalk = new DingTalkAlarmChannel(
                    dtProps, "app", (url, req) -> dingTalkRequests.add(req), null, FIXED_CLOCK);
            AlarmChannel lark = new LarkAlarmChannel(
                    larkProps, "app", (url, payload) -> larkPayloads.add(payload), FIXED_CLOCK);
            AlarmChannel custom = new AlarmChannel() {
                @Override
                public String getChannelType() {
                    return "wecom";
                }

                @Override
                public boolean isEnabled(AlarmScene scene, String routeKey) {
                    return scene == AlarmScene.BIZ_RESOURCE;
                }

                @Override
                public void send(AlarmMessage message) {
                    customMessages.add(message);
                }
            };

            // 即使传入“总是拒绝”的静默控制，分表巡检因无 dedupKey 也必须正常投递
            AlarmDispatcher dispatcher = new AlarmDispatcher(
                    List.of(dingTalk, lark, custom),
                    (key, window) -> false,
                    Runnable::run,
                    Duration.ofMinutes(5));
            this.tableNotify = new TableNotifyImpl(dispatcher);
        }
    }
}
