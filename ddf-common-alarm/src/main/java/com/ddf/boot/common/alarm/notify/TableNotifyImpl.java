package com.ddf.boot.common.alarm.notify;

import cn.hutool.core.collection.CollUtil;
import com.ddf.boot.common.alarm.config.DingTalkProperties;
import com.ddf.boot.common.alarm.config.LarkProperties;
import com.ddf.boot.common.alarm.enums.LarkAlarmLevelEnum;
import com.ddf.boot.common.alarm.model.LarkContentRequest;
import com.ddf.boot.common.alarm.model.LarkTag;
import com.ddf.boot.common.alarm.rule.tablescan.TableAutoCreateNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableColumnDefinition;
import com.ddf.boot.common.alarm.rule.tablescan.TableColumnDifference;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotExistNotifyInfo;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotify;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaDifference;
import com.ddf.boot.common.alarm.rule.tablescan.TableSchemaMismatchNotifyInfo;
import com.ddf.boot.common.alarm.util.DingTalkUtil;
import com.ddf.boot.common.alarm.util.LarkUtil;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * <p>description</p >
 *
 * @author rebot
 * @version 1.0
 * @since 2024/06/04 14:52
 */
@RequiredArgsConstructor
@Slf4j
public class TableNotifyImpl implements TableNotify {

    private final DingTalkProperties dingTalkProperties;
    private final LarkProperties larkProperties;
    private final SmartInitializingSingleton loadBalancedAsyncRestTemplateInitializer;

    /**
     * 单条通知最多展示的差异表数量。月分表动辄几十上百张，逐表发消息会撞上机器人限流
     * （钉钉自定义机器人约 20 条/分钟，超限会被封禁约 10 分钟），反而在最需要告警的大面积漂移场景丢消息。
     */
    private static final int MAX_TABLES_PER_NOTIFICATION = 20;

    /**
     * 每一类差异（缺失 / 多余 / 定义不一致）最多展示的字段数，超出部分只给出条数提示。
     */
    private static final int MAX_COLUMNS_PER_CATEGORY = 20;

    /**
     * Lark 卡片最多容纳的元素数。Lark 卡片模块数上限约 50，这里留出余量，
     * 避免卡片被平台拒绝（sendInteractiveMsgType 只会记录一行失败日志，告警会被静默丢弃）。
     */
    private static final int MAX_CARD_ELEMENTS = 40;

    /**
     * 钉钉消息体长度上限（机器人消息约 20KB），超出后截断并提示。
     */
    private static final int MAX_MARKDOWN_LENGTH = 15000;

    @Override
    public void notifyNotExistTables(TableNotExistNotifyInfo info) {
        notifyNotExistTablesToDingTalk(info);
        notifyNotExistTablesToLark(info);
    }

    /**
     * @param info 参数
     */
    private void notifyNotExistTablesToDingTalk(TableNotExistNotifyInfo info) {
        final DingTalkProperties.Properties propertiesBizResource = dingTalkProperties.getBizResource();
        if (Objects.isNull(propertiesBizResource) || !propertiesBizResource.isEnabled()) {
            return;
        }
        final List<String> nextMonthNotExistTables = info.getNextMonthNotExistTables();
        if (CollUtil.isEmpty(nextMonthNotExistTables)) {
            return;
        }
        StringBuilder sbl = new StringBuilder();
        sbl.append("# 数据表不存在: \n");
        appendOverviewMarkdown(sbl, "数据库", info.getDatabase(), "所属连接", compactUrl(info.getUrl()), "下月待检查表",
                nextMonthNotExistTables.size() + " 个");
        sbl.append("## 下月不存在的表列表(").append(nextMonthNotExistTables.size()).append("): \n");
        for (String table : nextMonthNotExistTables) {
            sbl.append("* ").append(table).append(" \n");
        }
        DingTalkUtil.sendMarkdownMsgToAll(propertiesBizResource.getSecret(), propertiesBizResource.getAccessToken(),
                "数据库表不存在", sbl.toString());
    }



    /**
     * 发送到Lark机器人
     */
    private void notifyNotExistTablesToLark(TableNotExistNotifyInfo info) {
        try {
            final List<String> nextMonthNotExistTables = info.getNextMonthNotExistTables();
            if (CollUtil.isEmpty(nextMonthNotExistTables)) {
                return;
            }
            final LarkProperties.Properties propertiesBizResource = larkProperties.getBizResource();
            if (Objects.isNull(propertiesBizResource) || !propertiesBizResource.isEnabled()) {
                return;
            }
            LarkContentRequest request = new LarkContentRequest();
            request.setContent(buildNotExistLarkContent(info));
            LarkUtil.sendPostMsgType(propertiesBizResource.getWebhookUrl(), propertiesBizResource.getSecret(),
                    "数据表不存在", request);
        } catch (Exception e) {
            log.error("发送lark异常告警失败", e);
        }
    }

    /**
     * @param info 参数
     */
    @Override
    public void notifyAuthCreateTable(TableAutoCreateNotifyInfo info) {
        notifyAuthCreateTableToLark(info);
        notifyAuthCreateTableToDingTalk(info);
    }

    private void notifyAuthCreateTableToDingTalk(TableAutoCreateNotifyInfo info) {
        final DingTalkProperties.Properties propertiesBizResource = dingTalkProperties.getBizResource();
        if (Objects.isNull(propertiesBizResource) || !propertiesBizResource.isEnabled()) {
            return;
        }
        StringBuilder sbl = new StringBuilder();
        sbl.append("# 数据表自动创建: \n");
        appendOverviewMarkdown(sbl, "数据库", info.getDatabase(), "所属连接", compactUrl(info.getUrl()), "当月表名",
                info.getCurrentMonthTableName(), "下月表名", info.getNextMonthTableName());
        sbl.append("## 预建表语句: \n").append(">").append(info.getCreateTableSql()).append(" \n");
        sbl.append("## 建表结果: \n").append(">").append(
                StringUtils.isBlank(info.getErrorMsg()) ? "创建成功 \n" : "创建失败 \n").append(
                StringUtils.defaultIfBlank(info.getErrorMsg(), info.getShowCreateTableSql())).append(" \n");
        DingTalkUtil.sendMarkdownMsgToAll(propertiesBizResource.getSecret(), propertiesBizResource.getAccessToken(),
                "自动创建表结构", sbl.toString());
    }


    /**
     * 使用lark通知建表结果
     */
    private void notifyAuthCreateTableToLark(TableAutoCreateNotifyInfo info) {
        try {
            final LarkProperties.Properties propertiesBizResource = larkProperties.getBizResource();
            if (Objects.isNull(propertiesBizResource) || !propertiesBizResource.isEnabled()) {
                return;
            }
            LarkContentRequest request = new LarkContentRequest();
            request.setContent(buildAutoCreateLarkContent(info));
            LarkUtil.sendPostMsgType(propertiesBizResource.getWebhookUrl(), propertiesBizResource.getSecret(),
                    "自动创建表结构", request);
        } catch (Exception e) {
            log.error("发送lark异常告警失败", e);
        }
    }

    /**
     * 将字段差异追加到消息体中，按缺失、多余、定义不一致三类分别展示。
     */
    private static void appendDifference(StringBuilder content, TableSchemaDifference difference) {
        if (!difference.getMissingColumns().isEmpty()) {
            content.append("#### 下月缺失字段: \n");
            appendColumnLines(content, difference.getMissingColumns().size(),
                    difference.getMissingColumns().subList(0, Math.min(MAX_COLUMNS_PER_CATEGORY,
                            difference.getMissingColumns().size())),
                    column -> "* " + column.getName() + " " + column.summary() + " \n");
        }
        if (!difference.getExtraColumns().isEmpty()) {
            content.append("#### 下月多余字段: \n");
            appendColumnLines(content, difference.getExtraColumns().size(),
                    difference.getExtraColumns().subList(0, Math.min(MAX_COLUMNS_PER_CATEGORY,
                            difference.getExtraColumns().size())),
                    column -> "* " + column.getName() + " " + column.summary() + " \n");
        }
        if (!difference.getChangedColumns().isEmpty()) {
            content.append("#### 定义不一致字段: \n");
            appendColumnLines(content, difference.getChangedColumns().size(),
                    difference.getChangedColumns().subList(0, Math.min(MAX_COLUMNS_PER_CATEGORY,
                            difference.getChangedColumns().size())),
                    column -> "* " + column.getName() + " \n"
                            + "  * 当月: " + column.getCurrentDefinition().summary() + " \n"
                            + "  * 下月: " + column.getNextDefinition().summary() + " \n");
        }
    }

    /**
     * 追加字段明细行，超出上限的部分只给出条数提示。
     *
     * @param content 消息体
     * @param total 该类字段总数
     * @param shown 实际展示的字段
     * @param formatter 单个字段的格式化
     */
    private static <T> void appendColumnLines(StringBuilder content, int total, List<T> shown,
            java.util.function.Function<T, String> formatter) {
        for (T column : shown) {
            content.append(formatter.apply(column));
        }
        if (total > shown.size()) {
            content.append(">还有 ").append(total - shown.size()).append(" 个字段未展示 \n");
        }
    }

    private static void appendOverviewMarkdown(StringBuilder content, String... labelValues) {
        content.append("## 概览: \n");
        for (int i = 0; i + 1 < labelValues.length; i += 2) {
            content.append(">").append(labelValues[i]).append(": ").append(labelValues[i + 1]).append(" \n");
        }
    }

    /**
     * 压缩长连接串，去掉查询参数，只保留主机和库名，避免 Lark 中一行过长。
     */
    private static String compactUrl(String url) {
        if (StringUtils.isBlank(url)) {
            return "-";
        }
        int queryIndex = url.indexOf('?');
        return queryIndex > 0 ? url.substring(0, queryIndex) : url;
    }

    /**
     * 月分表结构不一致通知，同时推送到 Lark 和钉钉。
     * <p>
     * 一次扫描产生的全部差异表合并为一条消息发送，避免逐表发送撞上机器人限流。
     */
    @Override
    public void notifySchemaMismatch(List<TableSchemaMismatchNotifyInfo> infos) {
        if (CollUtil.isEmpty(infos)) {
            return;
        }
        notifySchemaMismatchToLark(infos);
        notifySchemaMismatchToDingTalk(infos);
    }

    private void notifySchemaMismatchToDingTalk(List<TableSchemaMismatchNotifyInfo> infos) {
        final DingTalkProperties.Properties propertiesBizResource = dingTalkProperties.getBizResource();
        if (Objects.isNull(propertiesBizResource) || !propertiesBizResource.isEnabled()) {
            return;
        }
        DingTalkUtil.sendMarkdownMsgToAll(propertiesBizResource.getSecret(), propertiesBizResource.getAccessToken(),
                "月分表结构不一致", buildSchemaMismatchMarkdown(infos));
    }

    private void notifySchemaMismatchToLark(List<TableSchemaMismatchNotifyInfo> infos) {
        try {
            final LarkProperties.Properties propertiesBizResource = larkProperties.getBizResource();
            if (Objects.isNull(propertiesBizResource) || !propertiesBizResource.isEnabled()) {
                return;
            }
            LarkUtil.sendInteractiveMsgType(propertiesBizResource.getWebhookUrl(), propertiesBizResource.getSecret(),
                    buildSchemaMismatchCard(infos));
        } catch (Exception e) {
            log.error("发送Lark月分表结构告警失败", e);
        }
    }

    static List<List<LarkTag>> buildNotExistLarkContent(TableNotExistNotifyInfo info) {
        final List<String> nextMonthNotExistTables = info.getNextMonthNotExistTables();
        List<List<LarkTag>> content = new ArrayList<>();
        content.add(List.of(LarkTag.buildText("数据表不存在: ")));
        content.add(List.of(LarkTag.buildText("概览: ")));
        content.add(List.of(LarkTag.buildText("数据库 " + info.getDatabase())));
        content.add(List.of(LarkTag.buildText("连接 " + compactUrl(info.getUrl()))));
        content.add(List.of(LarkTag.buildText("下月待检查表 " + nextMonthNotExistTables.size() + " 个")));
        content.add(List.of(LarkTag.buildText("下月不存在的表列表(" + nextMonthNotExistTables.size() + "):")));
        for (String table : nextMonthNotExistTables) {
            content.add(List.of(LarkTag.buildText("• " + table)));
        }
        return content;
    }

    /**
     * 构建 Lark 自动建表通知内容，展示数据库连接、当月/下月表名和建表语句。
     */
    static List<List<LarkTag>> buildAutoCreateLarkContent(TableAutoCreateNotifyInfo info) {
        return List.of(List.of(LarkTag.buildText("数据表自动创建: ")),
                List.of(LarkTag.buildText("概览: ")),
                List.of(LarkTag.buildText("数据库 " + info.getDatabase())),
                List.of(LarkTag.buildText("连接 " + compactUrl(info.getUrl()))),
                List.of(LarkTag.buildText("当月 " + info.getCurrentMonthTableName())),
                List.of(LarkTag.buildText("下月 " + info.getNextMonthTableName())),
                List.of(LarkTag.buildText("预建表语句:")), List.of(LarkTag.buildText("• " + info.getCreateTableSql())),
                List.of(LarkTag.buildText("建表结果: " + (StringUtils.isBlank(info.getErrorMsg()) ? "创建成功" :
                        "创建失败: " + StringUtils.defaultIfBlank(info.getErrorMsg(), info.getShowCreateTableSql())))));
    }

    /**
     * 构建钉钉 Markdown 格式的结构差异告警消息。
     * <p>
     * 全部差异表合并为一条消息；展示的表数量、每类字段数量与消息体长度都有上限，
     * 超出部分只给出条数提示，避免消息超出机器人长度限制被拒收。
     */
    static String buildSchemaMismatchMarkdown(List<TableSchemaMismatchNotifyInfo> infos) {
        StringBuilder content = new StringBuilder("# 月分表结构不一致: \n");
        final TableSchemaMismatchNotifyInfo first = infos.get(0);
        appendOverviewMarkdown(content, "数据库", first.getDatabase(), "所属连接", compactUrl(first.getUrl()),
                "差异表数量", String.valueOf(infos.size()));
        int shown = 0;
        for (TableSchemaMismatchNotifyInfo info : infos) {
            if (shown >= MAX_TABLES_PER_NOTIFICATION || content.length() >= MAX_MARKDOWN_LENGTH) {
                break;
            }
            content.append("### ").append(info.getCurrentMonthTableName()).append(" → ")
                    .append(info.getNextMonthTableName()).append(": \n");
            appendDifference(content, info.getDifference());
            shown++;
        }
        if (shown < infos.size()) {
            content.append(">还有 ").append(infos.size() - shown).append(" 张表的差异未展示 \n");
        }
        if (content.length() > MAX_MARKDOWN_LENGTH) {
            content.setLength(MAX_MARKDOWN_LENGTH);
            content.append("\n>内容过长已截断 \n");
        }
        return content.toString();
    }

    static Map<String, Object> buildSchemaMismatchCard(List<TableSchemaMismatchNotifyInfo> infos) {
        Map<String, Object> card = new HashMap<>();
        Map<String, Object> config = new HashMap<>();
        config.put("wide_screen_mode", true);
        card.put("config", config);

        Map<String, Object> header = new HashMap<>();
        // 结构漂移属于需要关注的告警，header 颜色按告警级别渲染，避免显示为例行的 INFO 绿色
        header.put("template", LarkAlarmLevelEnum.WARNING.getTemplate());
        Map<String, Object> title = new HashMap<>();
        title.put("tag", "plain_text");
        title.put("content", "月分表结构不一致");
        header.put("title", title);
        card.put("header", header);

        List<Map<String, Object>> elements = new ArrayList<>();

        final TableSchemaMismatchNotifyInfo first = infos.get(0);
        List<Map<String, Object>> overviewFields = new ArrayList<>();
        overviewFields.add(buildField(true, "**数据库**\n" + first.getDatabase()));
        overviewFields.add(buildField(true, "**连接**\n" + compactUrl(first.getUrl())));
        overviewFields.add(buildField(true, "**差异表数量**\n" + infos.size()));
        Map<String, Object> overview = new HashMap<>();
        overview.put("tag", "div");
        overview.put("fields", overviewFields);
        elements.add(overview);
        elements.add(hr());

        int shownTables = 0;
        for (TableSchemaMismatchNotifyInfo info : infos) {
            // 元素总数是硬上限：Lark 卡片模块数上限约 50，超限卡片会被平台拒绝，
            // 而发送失败只会记录一行日志，告警就彻底丢了
            if (shownTables >= MAX_TABLES_PER_NOTIFICATION || elements.size() >= MAX_CARD_ELEMENTS) {
                break;
            }
            elements.add(sectionTitle(info.getCurrentMonthTableName() + " → " + info.getNextMonthTableName()));
            appendCardDifference(elements, info.getDifference());
            shownTables++;
        }
        if (shownTables < infos.size()) {
            elements.add(sectionTitle("还有 " + (infos.size() - shownTables) + " 张表的差异未展示"));
        }
        card.put("elements", elements);
        return card;
    }

    /**
     * 把字段差异追加到卡片元素列表，单类字段数量与剩余元素预算都有上限。
     */
    private static void appendCardDifference(List<Map<String, Object>> elements, TableSchemaDifference difference) {
        if (!difference.getMissingColumns().isEmpty()) {
            elements.add(sectionTitle("缺失字段(" + difference.getMissingColumns().size() + ")"));
            appendCardColumns(elements, difference.getMissingColumns(), column -> buildColumnBlock(column.getName(),
                    column.summary()));
        }
        if (!difference.getExtraColumns().isEmpty()) {
            elements.add(sectionTitle("多余字段(" + difference.getExtraColumns().size() + ")"));
            appendCardColumns(elements, difference.getExtraColumns(), column -> buildColumnBlock(column.getName(),
                    column.summary()));
        }
        if (!difference.getChangedColumns().isEmpty()) {
            elements.add(sectionTitle("定义不一致字段(" + difference.getChangedColumns().size() + ")"));
            appendCardColumns(elements, difference.getChangedColumns(), TableNotifyImpl::buildChangedColumnBlock);
        }
    }

    /**
     * 追加字段块，超出单类上限或元素预算时停止追加并给出提示。
     */
    private static <T> void appendCardColumns(List<Map<String, Object>> elements, List<T> columns,
            java.util.function.Function<T, Map<String, Object>> builder) {
        int added = 0;
        for (T column : columns) {
            if (added >= MAX_COLUMNS_PER_CATEGORY || elements.size() >= MAX_CARD_ELEMENTS) {
                break;
            }
            elements.add(builder.apply(column));
            added++;
        }
        if (added < columns.size() && elements.size() < MAX_CARD_ELEMENTS) {
            elements.add(sectionTitle("还有 " + (columns.size() - added) + " 个字段未展示"));
        }
    }

    private static Map<String, Object> buildField(boolean isShort, String markdown) {
        Map<String, Object> field = new HashMap<>();
        field.put("is_short", isShort);
        Map<String, Object> text = new HashMap<>();
        text.put("tag", "lark_md");
        text.put("content", markdown);
        field.put("text", text);
        return field;
    }

    private static Map<String, Object> buildColumnBlock(String name, String summary) {
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(buildField(true, "**字段**\n" + name));
        fields.add(buildField(true, "**定义**\n" + summary));
        Map<String, Object> div = new HashMap<>();
        div.put("tag", "div");
        div.put("fields", fields);
        return div;
    }

    private static Map<String, Object> buildChangedColumnBlock(TableColumnDifference column) {
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(buildField(true, "**字段**\n" + column.getName()));
        fields.add(buildField(true, "**当月定义**\n" + column.getCurrentDefinition().summary()));
        fields.add(buildField(true, "**下月定义**\n" + column.getNextDefinition().summary()));
        Map<String, Object> div = new HashMap<>();
        div.put("tag", "div");
        div.put("fields", fields);
        return div;
    }

    private static Map<String, Object> sectionTitle(String text) {
        return LarkUtil.buildDivLarkMd("**" + text + "**");
    }

    private static Map<String, Object> hr() {
        Map<String, Object> hr = new HashMap<>();
        hr.put("tag", "hr");
        return hr;
    }
}
