package com.ddf.boot.common.alarm.model;

import com.ddf.boot.common.alarm.enums.AlarmLevel;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.Builder;
import lombok.Value;

/**
 * 平台无关的结构化告警消息载体。
 * <p>
 * 既支持简单的「标题 + 行列表」消息，也支持「概览字段 + 分段区块」的富结构消息；
 * 各告警渠道按自身能力渲染（例如钉钉渲染为 Markdown，Lark 按结构选择富文本或交互卡片）。
 * </p>
 *
 * @author snowball
 * @version 1.0
 */
@Value
@Builder
public class AlarmMessage {

    /**
     * 告警标题
     */
    String title;

    /**
     * 告警场景，决定渠道路由至哪组接收端配置
     */
    @Builder.Default
    AlarmScene scene = AlarmScene.CODE_EXCEPTION;

    /**
     * 告警级别，用于平台渲染视觉等级
     */
    @Builder.Default
    AlarmLevel level = AlarmLevel.CRITICAL;

    /**
     * 可选路由键（CODE_EXCEPTION 场景为空时默认回退为当前应用名；BIZ_RESOURCE 场景为空时不回退应用名，直接使用各渠道默认 bizResource 配置）
     */
    String routeKey;

    /**
     * 简单文本行列表（非富结构消息使用）
     */
    @Builder.Default
    List<String> lines = Collections.emptyList();

    /**
     * 顶部概览键值对（富结构消息使用，如数据库、连接、表数量等）
     */
    @Builder.Default
    List<Field> overview = Collections.emptyList();

    /**
     * 分段明细区块（富结构消息使用，每个区块可包含条目行或键值对行）
     */
    @Builder.Default
    List<Section> sections = Collections.emptyList();

    /**
     * 是否 @ 所有人
     */
    @Builder.Default
    boolean atAll = true;

    /**
     * 静默窗口去重键；为空时跳过静默窗口检查
     */
    String dedupKey;

    /**
     * 单条消息自定义静默窗口时长；为空时使用分发器默认配置
     */
    Duration silenceDuration;

    public AlarmMessage(String title, AlarmScene scene, AlarmLevel level, String routeKey,
            List<String> lines, List<Field> overview, List<Section> sections,
            boolean atAll, String dedupKey, Duration silenceDuration) {
        this.title = title;
        this.scene = scene != null ? scene : AlarmScene.CODE_EXCEPTION;
        this.level = level != null ? level : AlarmLevel.CRITICAL;
        this.routeKey = routeKey;
        this.lines = copyNonNull(lines);
        this.overview = copyNonNull(overview);
        this.sections = copyNonNull(sections);
        this.atAll = atAll;
        this.dedupKey = dedupKey;
        this.silenceDuration = silenceDuration;
    }

    /**
     * 快速构造简单行式告警消息（默认 CODE_EXCEPTION / CRITICAL / @all）。
     */
    public static AlarmMessage of(String title, List<String> lines) {
        return AlarmMessage.builder()
                .title(title)
                .lines(lines)
                .build();
    }

    /**
     * 是否包含结构化概览或分段区块（用于渠道选择富卡片/结构化 Markdown 渲染）。
     */
    public boolean isStructured() {
        return !overview.isEmpty() || !sections.isEmpty();
    }

    private static <T> List<T> copyNonNull(List<T> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> copy = new ArrayList<>(source.size());
        for (T item : source) {
            if (item != null) {
                copy.add(item);
            }
        }
        return copy.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(copy);
    }

    /**
     * 结构化键值对字段。
     */
    @Value
    public static class Field {
        String label;
        String value;

        public Field(String label, String value) {
            this.label = label == null ? "" : label;
            this.value = value == null ? "-" : value;
        }

        public static Field of(String label, String value) {
            return new Field(label, value);
        }
    }

    /**
     * 结构化内容区块。
     */
    @Value
    public static class Section {
        String title;
        List<String> items;
        List<List<Field>> fieldRows;

        public Section(String title, List<String> items, List<List<Field>> fieldRows) {
            this.title = title;
            this.items = copyNonNull(items);
            if (fieldRows == null || fieldRows.isEmpty()) {
                this.fieldRows = Collections.emptyList();
            } else {
                List<List<Field>> copy = new ArrayList<>(fieldRows.size());
                for (List<Field> row : fieldRows) {
                    List<Field> normalizedRow = copyNonNull(row);
                    if (!normalizedRow.isEmpty()) {
                        copy.add(normalizedRow);
                    }
                }
                this.fieldRows = copy.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(copy);
            }
        }

        public static Section ofItems(String title, List<String> items) {
            return new Section(title, items, Collections.emptyList());
        }

        public static Section ofFieldRows(String title, List<List<Field>> fieldRows) {
            return new Section(title, Collections.emptyList(), fieldRows);
        }

        public static Section heading(String title) {
            return new Section(title, Collections.emptyList(), Collections.emptyList());
        }
    }
}
