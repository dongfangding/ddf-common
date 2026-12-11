package com.ddf.boot.common.api.util;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 富文本
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Data
@AllArgsConstructor(staticName = "of")
@NoArgsConstructor
@Builder
public class RichText {

    /**
     * 片段类型：普通片段为 {@code text}，高亮片段为 {@code highlight}
     *
     * @see com.ddf.boot.common.api.util.RichTextUtil#TYPE_TEXT
     * @see com.ddf.boot.common.api.util.RichTextUtil#TYPE_HIGHLIGHT
     */
    private String type;

    /**
     * 片段文本内容
     */
    private String content;

    /**
     * 片段颜色（十六进制值，如 {@code #FF0000}）
     */
    private String color;
}
