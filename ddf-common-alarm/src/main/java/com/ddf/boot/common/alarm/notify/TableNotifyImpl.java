package com.ddf.boot.common.alarm.notify;

import cn.hutool.core.collection.CollUtil;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.enums.AlarmLevel;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.alarm.rule.tablescan.TableAutoCreateNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableColumnDefinition;
import com.ddf.boot.common.alarm.rule.tablescan.TableColumnDifference;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotExistNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotify;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaDifference;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaMismatchNotifyInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.apache.commons.lang3.StringUtils;

/**
 * 分表巡检告警实现：只负责将巡检结果构建为带截断保护的平台无关 {@link AlarmMessage}，
 * 经由统一 {@link AlarmDispatcher} 扇出至所有在 {@link AlarmScene#BIZ_RESOURCE} 场景下启用的渠道。
 *
 * @author rebot
 * @version 1.0
 * @since 2024/06/04 14:52
 */
public class TableNotifyImpl implements TableNotify {

    /**
     * 单条通知最多展示的差异表数量，避免大面积漂移时消息超出平台上限。
     */
    static final int MAX_TABLES_PER_NOTIFICATION = 20;

    /**
     * 每一类差异（缺失 / 多余 / 定义不一致）最多展示的字段数，超出部分只给出条数提示。
     */
    static final int MAX_COLUMNS_PER_CATEGORY = 20;

    private final AlarmDispatcher alarmDispatcher;
    private final Supplier<String> mappingCodeSupplier;

    /**
     * 构造分表巡检通知实现（未指定路由键时走渠道默认 {@code bizResource} 配置）。
     *
     * @param alarmDispatcher 统一告警分发器
     */
    public TableNotifyImpl(AlarmDispatcher alarmDispatcher) {
        this(alarmDispatcher, () -> null);
    }

    /**
     * 构造分表巡检通知实现，并支持动态提供业务资源路由键 {@code mappingCode}。
     *
     * @param alarmDispatcher 统一告警分发器
     * @param mappingCodeSupplier 可选业务资源路由键提供器
     */
    public TableNotifyImpl(AlarmDispatcher alarmDispatcher, Supplier<String> mappingCodeSupplier) {
        this.alarmDispatcher = Objects.requireNonNull(alarmDispatcher, "alarmDispatcher must not be null");
        this.mappingCodeSupplier = mappingCodeSupplier != null ? mappingCodeSupplier : () -> null;
    }

    @Override
    public void notifyNotExistTables(TableNotExistNotifyInfo info) {
        if (Objects.isNull(info) || CollUtil.isEmpty(info.getNextMonthNotExistTables())) {
            return;
        }
        alarmDispatcher.dispatch(buildNotExistMessage(info));
    }

    @Override
    public void notifyAuthCreateTable(TableAutoCreateNotifyInfo info) {
        if (Objects.isNull(info)) {
            return;
        }
        alarmDispatcher.dispatch(buildAutoCreateMessage(info));
    }

    @Override
    public void notifySchemaMismatch(List<TableSchemaMismatchNotifyInfo> infos) {
        if (CollUtil.isEmpty(infos)) {
            return;
        }
        alarmDispatcher.dispatch(buildSchemaMismatchMessage(infos));
    }

    AlarmMessage buildNotExistMessage(TableNotExistNotifyInfo info) {
        List<String> tables = info.getNextMonthNotExistTables();
        List<AlarmMessage.Field> overview = List.of(
                AlarmMessage.Field.of("数据库", info.getDatabase()),
                AlarmMessage.Field.of("所属连接", compactUrl(info.getUrl())),
                AlarmMessage.Field.of("下月待检查表", tables.size() + " 个"));
        List<AlarmMessage.Section> sections = List.of(
                AlarmMessage.Section.ofItems("下月不存在的表列表(" + tables.size() + ")", tables));
        return AlarmMessage.builder()
                .title("数据表不存在")
                .scene(AlarmScene.BIZ_RESOURCE)
                .level(AlarmLevel.WARNING)
                .routeKey(resolveMappingCode())
                .overview(overview)
                .sections(sections)
                .atAll(true)
                .build();
    }

    AlarmMessage buildAutoCreateMessage(TableAutoCreateNotifyInfo info) {
        boolean success = StringUtils.isBlank(info.getErrorMsg());
        List<AlarmMessage.Field> overview = List.of(
                AlarmMessage.Field.of("数据库", info.getDatabase()),
                AlarmMessage.Field.of("所属连接", compactUrl(info.getUrl())),
                AlarmMessage.Field.of("当月表名", info.getCurrentMonthTableName()),
                AlarmMessage.Field.of("下月表名", info.getNextMonthTableName()));
        String resultDetail = success
                ? "创建成功" + (StringUtils.isNotBlank(info.getShowCreateTableSql()) ? " · " + info.getShowCreateTableSql() : "")
                : "创建失败: " + info.getErrorMsg();
        List<AlarmMessage.Section> sections = List.of(
                AlarmMessage.Section.ofItems("预建表语句", List.of(StringUtils.defaultString(info.getCreateTableSql()))),
                AlarmMessage.Section.ofItems("建表结果", List.of(resultDetail)));
        return AlarmMessage.builder()
                .title("自动创建表结构")
                .scene(AlarmScene.BIZ_RESOURCE)
                .level(success ? AlarmLevel.INFO : AlarmLevel.CRITICAL)
                .routeKey(resolveMappingCode())
                .overview(overview)
                .sections(sections)
                .atAll(true)
                .build();
    }

    AlarmMessage buildSchemaMismatchMessage(List<TableSchemaMismatchNotifyInfo> infos) {
        TableSchemaMismatchNotifyInfo first = infos.get(0);
        List<AlarmMessage.Field> overview = List.of(
                AlarmMessage.Field.of("数据库", first.getDatabase()),
                AlarmMessage.Field.of("连接", compactUrl(first.getUrl())),
                AlarmMessage.Field.of("差异表数量", String.valueOf(infos.size())));

        List<AlarmMessage.Section> sections = new ArrayList<>();
        int shownTables = 0;
        for (TableSchemaMismatchNotifyInfo info : infos) {
            if (shownTables >= MAX_TABLES_PER_NOTIFICATION) {
                break;
            }
            sections.add(AlarmMessage.Section.heading(
                    info.getCurrentMonthTableName() + " → " + info.getNextMonthTableName()));
            appendDifferenceSections(sections, info.getDifference());
            shownTables++;
        }
        if (shownTables < infos.size()) {
            sections.add(AlarmMessage.Section.heading("还有 " + (infos.size() - shownTables) + " 张表的差异未展示"));
        }

        return AlarmMessage.builder()
                .title("月分表结构不一致")
                .scene(AlarmScene.BIZ_RESOURCE)
                .level(AlarmLevel.WARNING)
                .routeKey(resolveMappingCode())
                .overview(overview)
                .sections(sections)
                .atAll(true)
                .build();
    }

    private void appendDifferenceSections(List<AlarmMessage.Section> sections, TableSchemaDifference difference) {
        if (!difference.getMissingColumns().isEmpty()) {
            appendSimpleColumnSection(sections, "缺失字段(" + difference.getMissingColumns().size() + ")",
                    difference.getMissingColumns());
        }
        if (!difference.getExtraColumns().isEmpty()) {
            appendSimpleColumnSection(sections, "多余字段(" + difference.getExtraColumns().size() + ")",
                    difference.getExtraColumns());
        }
        if (!difference.getChangedColumns().isEmpty()) {
            appendChangedColumnSection(sections, "定义不一致字段(" + difference.getChangedColumns().size() + ")",
                    difference.getChangedColumns());
        }
    }

    private void appendSimpleColumnSection(List<AlarmMessage.Section> sections, String title,
            List<TableColumnDefinition> columns) {
        List<List<AlarmMessage.Field>> rows = new ArrayList<>();
        int limit = Math.min(MAX_COLUMNS_PER_CATEGORY, columns.size());
        for (int i = 0; i < limit; i++) {
            TableColumnDefinition col = columns.get(i);
            rows.add(List.of(
                    AlarmMessage.Field.of("字段", col.getName()),
                    AlarmMessage.Field.of("定义", col.summary())));
        }
        sections.add(AlarmMessage.Section.ofFieldRows(title, rows));
        if (columns.size() > limit) {
            sections.add(AlarmMessage.Section.heading("还有 " + (columns.size() - limit) + " 个字段未展示"));
        }
    }

    private void appendChangedColumnSection(List<AlarmMessage.Section> sections, String title,
            List<TableColumnDifference> columns) {
        List<List<AlarmMessage.Field>> rows = new ArrayList<>();
        int limit = Math.min(MAX_COLUMNS_PER_CATEGORY, columns.size());
        for (int i = 0; i < limit; i++) {
            TableColumnDifference col = columns.get(i);
            rows.add(List.of(
                    AlarmMessage.Field.of("字段", col.getName()),
                    AlarmMessage.Field.of("当月定义", col.getCurrentDefinition().summary()),
                    AlarmMessage.Field.of("下月定义", col.getNextDefinition().summary())));
        }
        sections.add(AlarmMessage.Section.ofFieldRows(title, rows));
        if (columns.size() > limit) {
            sections.add(AlarmMessage.Section.heading("还有 " + (columns.size() - limit) + " 个字段未展示"));
        }
    }

    private String resolveMappingCode() {
        return StringUtils.trimToNull(mappingCodeSupplier.get());
    }

    /**
     * 压缩长连接串，去掉查询参数及 {@code user:pass@} 凭据片段，只保留协议、主机与库名。
     */
    static String compactUrl(String url) {
        if (StringUtils.isBlank(url)) {
            return "-";
        }
        int queryIndex = url.indexOf('?');
        String base = queryIndex >= 0 ? url.substring(0, queryIndex) : url;
        int schemeEnd = base.indexOf("://");
        if (schemeEnd >= 0) {
            int authorityStart = schemeEnd + 3;
            int pathStart = base.indexOf('/', authorityStart);
            int authorityEnd = pathStart >= 0 ? pathStart : base.length();
            int atIndex = base.lastIndexOf('@', authorityEnd - 1);
            if (atIndex >= authorityStart) {
                base = base.substring(0, authorityStart) + base.substring(atIndex + 1);
            }
        }
        return StringUtils.isBlank(base) ? "-" : base;
    }
}
