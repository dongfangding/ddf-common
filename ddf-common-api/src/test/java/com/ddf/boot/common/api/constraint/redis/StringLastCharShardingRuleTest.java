package com.ddf.boot.common.api.constraint.redis;

import com.ddf.boot.common.api.exception.ServerErrorException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link StringLastCharShardingRule} 边界回归测试。
 * <p>重点覆盖 {@code shardingMod} 与分片字段长度的三种关系，其中
 * {@code shardingMod == length} 为近期修复的回归点：此前 {@code shardingMod >= length}
 * 误判导致返回空字符串，修复后应返回完整字符串。</p>
 *
 * @author snowball
 */
class StringLastCharShardingRuleTest {

    @Test
    @DisplayName("shardingMod < length 时返回末尾 N 个字符")
    void shardingModLessThanLengthReturnsLastNChars() {
        StringLastCharShardingRule rule = StringLastCharShardingRule.of(0, 3);

        assertThat(rule.getSharding("abcdef")).isEqualTo("def");
    }

    @Test
    @DisplayName("shardingMod == length 时返回完整字符串（回归点）")
    void shardingModEqualToLengthReturnsWholeString() {
        StringLastCharShardingRule rule = StringLastCharShardingRule.of(0, 6);

        assertThat(rule.getSharding("abcdef")).isEqualTo("abcdef");
    }

    @Test
    @DisplayName("shardingMod > length 时兜底返回空字符串")
    void shardingModGreaterThanLengthReturnsEmpty() {
        StringLastCharShardingRule rule = StringLastCharShardingRule.of(0, 10);

        assertThat(rule.getSharding("abcdef")).isEmpty();
    }

    @Test
    @DisplayName("分片字段下标越界时抛出 ServerErrorException")
    void shardingKeyIndexOutOfBoundsThrows() {
        StringLastCharShardingRule rule = StringLastCharShardingRule.of(5, 3);

        assertThatThrownBy(() -> rule.getSharding("abcdef")).isInstanceOf(ServerErrorException.class);
    }
}
