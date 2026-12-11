package com.ddf.boot.common.core.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * ResourceUrlUtil 测试
 *
 * @author Codex
 * @since 2026/04/20
 */
class ResourceUrlUtilTest {

    @Test
    @DisplayName("wrapAbsolutePath 应补齐相对路径并保持绝对路径不变")
    void shouldWrapAbsolutePath() {
        assertEquals("https://cdn.example.com/avatar.png",
                ResourceUrlUtil.wrapAbsolutePath("https://cdn.example.com", "avatar.png"));
        assertEquals("http://static.example.com/avatar.png",
                ResourceUrlUtil.wrapAbsolutePath("https://cdn.example.com", "http://static.example.com/avatar.png"));
        assertNull(ResourceUrlUtil.wrapAbsolutePath(null, "avatar.png"));
    }

    @Test
    @DisplayName("wrapRelativePath 应从绝对路径中截取前缀")
    void shouldWrapRelativePath() {
        assertEquals("/avatar.png",
                ResourceUrlUtil.wrapRelativePath("https://cdn.example.com", "https://cdn.example.com/avatar.png"));
        assertEquals("avatar.png", ResourceUrlUtil.wrapRelativePath("https://cdn.example.com", "avatar.png"));
        assertNull(ResourceUrlUtil.wrapRelativePath("https://cdn.example.com", null));
    }

    @Test
    @DisplayName("getScheme 应解析协议")
    void shouldGetScheme() {
        assertEquals("https", ResourceUrlUtil.getScheme("https://example.com/path"));
        assertEquals("http", ResourceUrlUtil.getScheme("http://example.com"));
    }

    @Test
    @DisplayName("getDomain 应解析域名")
    void shouldGetDomain() {
        assertEquals("example.com", ResourceUrlUtil.getDomain("https://example.com/path"));
        assertEquals("cdn.example.com", ResourceUrlUtil.getDomain("http://cdn.example.com/a/b.png"));
    }

    @Test
    @DisplayName("getRelativePath 应解析资源路径")
    void shouldGetRelativePath() {
        assertEquals("/path", ResourceUrlUtil.getRelativePath("https://example.com/path"));
        assertEquals("/a/b.png", ResourceUrlUtil.getRelativePath("http://cdn.example.com/a/b.png"));
    }
}
