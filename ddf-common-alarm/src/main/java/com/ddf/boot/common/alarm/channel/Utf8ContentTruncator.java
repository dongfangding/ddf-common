package com.ddf.boot.common.alarm.channel;

/**
 * 基于 UTF-8 字节预算的文本计量与截断工具，严格保证不在 UTF-16 代理对中间切分。
 *
 * @author snowball
 * @version 1.0
 */
final class Utf8ContentTruncator {

    private Utf8ContentTruncator() {
    }

    /**
     * 计算文本按 UTF-8 编码后的精确字节数（与 {@code String.getBytes(UTF_8).length} 一致）。
     *
     * @param text 待计量文本
     * @return UTF-8 字节数
     */
    static int utf8ByteLength(CharSequence text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int bytes = 0;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c <= 0x7F) {
                bytes += 1;
            } else if (c <= 0x7FF) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(text.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else if (Character.isSurrogate(c)) {
                bytes += 1;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    /**
     * 按最大 UTF-8 字节数安全截断文本，绝不拆分 UTF-16 代理对。
     *
     * @param text     原始文本
     * @param maxBytes 允许的最大 UTF-8 字节数
     * @return 截断后的文本（UTF-8 字节数保证 {@code <= maxBytes}）
     */
    static String truncateByUtf8Bytes(String text, int maxBytes) {
        if (text == null || text.isEmpty() || maxBytes <= 0) {
            return "";
        }
        int bytes = 0;
        int len = text.length();
        int i = 0;
        while (i < len) {
            char c = text.charAt(i);
            int charBytes;
            int charStep = 1;
            if (c <= 0x7F) {
                charBytes = 1;
            } else if (c <= 0x7FF) {
                charBytes = 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(text.charAt(i + 1))) {
                charBytes = 4;
                charStep = 2;
            } else if (Character.isSurrogate(c)) {
                charBytes = 1;
            } else {
                charBytes = 3;
            }
            if (bytes + charBytes > maxBytes) {
                break;
            }
            bytes += charBytes;
            i += charStep;
        }
        return i == len ? text : text.substring(0, i);
    }
}
