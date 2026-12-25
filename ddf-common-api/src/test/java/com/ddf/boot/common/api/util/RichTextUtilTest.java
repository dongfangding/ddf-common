package com.ddf.boot.common.api.util;

import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RichTextUtil 测试类
 */
class RichTextUtilTest {

    @Test
    @DisplayName("切分结果拼接后必须完整还原原文")
    void shouldReconstructOriginalContent() {
        final List<RichText> result = RichTextUtil.build("abab ab", "ab", "b");

        assertThat(result.stream().map(RichText::getContent).collect(Collectors.joining())).isEqualTo("abab ab");
    }

    @Test
    @DisplayName("同一关键词的全部出现位置都应高亮")
    void shouldHighlightEveryOccurrence() {
        final List<RichText> result = RichTextUtil.build("aXaXa", "X");

        assertThat(result).filteredOn(r -> RichTextUtil.TYPE_HIGHLIGHT.equals(r.getType())).extracting(
                RichText::getContent).containsExactly("X", "X");
    }

    @Test
    @DisplayName("起始位置相同时长关键词优先，短关键词不得吞掉长关键词")
    void longerKeywordShouldWinAtSameStart() {
        final List<RichText> result = RichTextUtil.build("abcd", "abc", "abcd");

        assertThat(result).filteredOn(r -> RichTextUtil.TYPE_HIGHLIGHT.equals(r.getType())).extracting(
                RichText::getContent).containsExactly("abcd");
        assertThat(result.stream().map(RichText::getContent).collect(Collectors.joining())).isEqualTo("abcd");
    }

    @Test
    @DisplayName("重叠片段应被跳过，拼接结果仍还原原文")
    void shouldSkipOverlappingSegments() {
        final List<RichText> result = RichTextUtil.build("aaaa", "aa", "aaa");

        assertThat(result.stream().map(RichText::getContent).collect(Collectors.joining())).isEqualTo("aaaa");
        assertThat(result).filteredOn(r -> RichTextUtil.TYPE_HIGHLIGHT.equals(r.getType())).extracting(
                RichText::getContent).containsExactly("aaa");
    }

    @Test
    @DisplayName("空白内容与空关键词应返回单个普通片段")
    void shouldHandleBlankInput() {
        assertThat(RichTextUtil.build(null)).hasSize(1);
        assertThat(RichTextUtil.build("  ")).hasSize(1);
        assertThat(RichTextUtil.build("abc")).hasSize(1);
        assertThat(RichTextUtil.build("abc", (String[]) null)).hasSize(1);
        assertThat(RichTextUtil.build("abc", "")).hasSize(1);
    }

    @Test
    @DisplayName("自定义颜色应分别作用于普通片段与高亮片段")
    void shouldApplyCustomColors() {
        final List<RichText> result = RichTextUtil.buildWithColor("a-b", "#111111", "#222222", "b");

        assertThat(result).filteredOn(r -> RichTextUtil.TYPE_TEXT.equals(r.getType()))
                .extracting(RichText::getColor)
                .containsOnly("#111111");
        assertThat(result).filteredOn(r -> RichTextUtil.TYPE_HIGHLIGHT.equals(r.getType())).extracting(
                RichText::getColor).containsOnly("#222222");
    }
}
