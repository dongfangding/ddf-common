package com.ddf.boot.common.api.util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.apache.commons.lang3.StringUtils;

/**
 * 富文本构造工具：将完整文案按高亮关键字切分为带颜色属性的 {@link RichText} 片段列表。
 *
 * @author Snowball
 * @since 2026/12/11
 */
public final class RichTextUtil {

    private static final String DEFAULT_TEXT_COLOR = "#000000";
    private static final String DEFAULT_HIGHLIGHT_COLOR = "#FF0000";

    /**
     * 普通片段类型
     */
    public static final String TYPE_TEXT = "text";

    /**
     * 高亮片段类型
     */
    public static final String TYPE_HIGHLIGHT = "highlight";

    private RichTextUtil() {
    }

    /**
     * 使用默认颜色
     *
     * @param content 完整文案
     * @param highlights 需要高亮的关键字（顺序无关）
     */
    public static List<RichText> build(String content, String... highlights) {
        return buildWithColor(content, DEFAULT_TEXT_COLOR, DEFAULT_HIGHLIGHT_COLOR, highlights);
    }

    /**
     * 自定义颜色
     *
     * @param content 完整文案
     * @param textColor 普通文字颜色
     * @param highlightColor 高亮文字颜色
     * @param highlights 需要高亮的关键字（顺序无关）
     */
    public static List<RichText> buildWithColor(String content, String textColor, String highlightColor,
            String... highlights) {

        if (StringUtils.isBlank(content)) {
            return List.of(text("", textColor));
        }

        if (highlights == null || highlights.length == 0) {
            return List.of(text(content, textColor));
        }

        List<Segment> segments = new ArrayList<>();

        for (String h : highlights) {
            if (StringUtils.isBlank(h)) {
                continue;
            }
            // 扫描关键词的全部出现位置，而不仅是第一次出现
            int index = content.indexOf(h);
            while (index >= 0) {
                segments.add(new Segment(index, index + h.length(), h));
                index = content.indexOf(h, index + h.length());
            }
        }

        // 按起始位置排序；起始位置相同时优先取更长（更具体）的关键词，避免短关键词吞掉长关键词的前缀
        segments.sort(Comparator.comparingInt(Segment::start)
                .thenComparing(Comparator.comparingInt(Segment::end).reversed()));

        List<RichText> result = new ArrayList<>();
        int cursor = 0;

        for (Segment seg : segments) {
            // 跳过重叠/重复片段（如关键词互为子串、同一关键词重复传入），保证 cursor 单调不回退，拼接结果始终还原原文
            if (seg.start() < cursor) {
                continue;
            }
            if (cursor < seg.start()) {
                result.add(text(content.substring(cursor, seg.start()), textColor));
            }

            result.add(highlight(seg.value(), highlightColor));
            cursor = seg.end();
        }

        if (cursor < content.length()) {
            result.add(text(content.substring(cursor), textColor));
        }

        // 统一返回不可变列表，避免调用方在不同入参路径下得到可变/不可变两种契约
        return List.copyOf(result);
    }

    // ===== 小工具 =====

    private static RichText text(String content, String color) {
        return RichText.builder().type(TYPE_TEXT).content(content).color(color).build();
    }

    /**
     * 高亮片段使用独立的 type，便于渲染端区分普通片段与高亮片段
     * （否则 highlight 与 text 产出的结构完全一致，"高亮"语义只能靠颜色隐式表达）
     */
    private static RichText highlight(String content, String color) {
        return RichText.builder().type(TYPE_HIGHLIGHT).content(content).color(color).build();
    }

    private record Segment(int start, int end, String value) {
    }
}
