package com.ddf.boot.common.redis.helper;

import com.ddf.boot.common.redis.response.ZsetRecentDaysAggregateResponse;
import com.ddf.boot.common.redis.response.ZsetSnapshotPageResponse;
import com.ddf.boot.common.redis.response.ZsetSnapshotResult;
import com.ddf.boot.common.redis.response.ZsetSumDiffResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 新增 Lua 场景 helper 方法的参数校验与结果解析测试。
 *
 * @author Snowball
 */
class RedisNewScriptMethodsTest {

    @Test
    @DisplayName("zsetRecentDaysAggregateQuery 参数校验：空 key / 非正 days / maxRetainDays 小于 days 应快速失败")
    void recentDaysAggregateQueryShouldValidateParameters() {
        RedisTemplateHelper helper = new RedisTemplateHelper(mock(StringRedisTemplate.class),
                mock(RedissonClient.class));

        assertThrows(IllegalArgumentException.class,
                () -> helper.zsetRecentDaysAggregateQuery("", 20261118, 7, true, 30));
        assertThrows(IllegalArgumentException.class,
                () -> helper.zsetRecentDaysAggregateQuery("demo:key", 20261118, 0, true, 30));
        assertThrows(IllegalArgumentException.class,
                () -> helper.zsetRecentDaysAggregateQuery("demo:key", 20261118, 7, true, 3));
        assertThrows(NullPointerException.class,
                () -> helper.zsetRecentDaysAggregateQuery("demo:key", null, 7, true, 30));
    }

    @Test
    @DisplayName("zsetRecentDaysAggregateIncrease 空结果应返回空响应而非 null")
    void recentDaysAggregateIncreaseShouldReturnEmptyOnBlank() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any(), any()))
                .thenReturn(null);
        RedisTemplateHelper helper = new RedisTemplateHelper(redisTemplate, mock(RedissonClient.class));

        ZsetRecentDaysAggregateResponse response = helper.zsetRecentDaysAggregateIncrease(
                "demo:key", 20261118, 1L, 7, true, 30);

        assertEquals(0L, response.getTotalScore());
        assertEquals(0, response.getActualDayCount());
    }

    @Test
    @DisplayName("hashPutAllOverwrite 参数校验：空 key / null map 应快速失败")
    void hashPutAllOverwriteShouldValidateParameters() {
        RedisTemplateHelper helper = new RedisTemplateHelper(mock(StringRedisTemplate.class),
                mock(RedissonClient.class));

        assertThrows(IllegalArgumentException.class, () -> helper.hashPutAllOverwrite("", java.util.Map.of("a", "b")));
        assertThrows(NullPointerException.class, () -> helper.hashPutAllOverwrite("demo:key", null));
    }

    @Test
    @DisplayName("zSetAddWithSnapshot 参数校验：空 baseKey / null member / 非有限 score / 亚秒 ttl 应快速失败")
    void zSetAddWithSnapshotShouldValidateParameters() {
        RedisTemplateHelper helper = new RedisTemplateHelper(mock(StringRedisTemplate.class),
                mock(RedissonClient.class));

        assertThrows(IllegalArgumentException.class, () -> helper.zSetAddWithSnapshot("", "m", "m", 1.0, "{}",
                Duration.ofSeconds(60)));
        assertThrows(NullPointerException.class, () -> helper.zSetAddWithSnapshot("demo:key", null, "m", 1.0, "{}",
                Duration.ofSeconds(60)));
        assertThrows(IllegalArgumentException.class, () -> helper.zSetAddWithSnapshot("demo:key", "m", "m",
                Double.NaN, "{}", Duration.ofSeconds(60)));
        assertThrows(IllegalArgumentException.class, () -> helper.zSetAddWithSnapshot("demo:key", "m", "m", 1.0, "{}",
                Duration.ofMillis(500)));
    }

    @Test
    @DisplayName("zSetSnapshotBatchRead 空 members 应返回空列表")
    void snapshotBatchReadShouldReturnEmptyOnEmptyMembers() {
        RedisTemplateHelper helper = new RedisTemplateHelper(mock(StringRedisTemplate.class),
                mock(RedissonClient.class));

        List<ZsetSnapshotResult> results = helper.zSetSnapshotBatchRead("demo:key", List.of());

        assertEquals(0, results.size());
    }

    @Test
    @DisplayName("zSetSnapshotPageRead 应解析脚本返回的 JSON 契约：快照缺失为 null、空页保留 totalElements")
    void snapshotPageReadShouldParseScriptJsonContract() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any()))
                .thenReturn("{\"totalElements\":2,\"list\":[{\"member\":\"m1\",\"score\":1.5,"
                        + "\"snapshotJson\":null}]}");
        RedisTemplateHelper helper = new RedisTemplateHelper(redisTemplate, mock(RedissonClient.class));

        ZsetSnapshotPageResponse response = helper.zSetSnapshotPageRead("demo:key", 0, 10);

        assertEquals(2L, response.getTotalElements());
        assertEquals(1, response.getList().size());
        assertEquals("m1", response.getList().get(0).getMember());
        assertNull(response.getList().get(0).getSnapshotJson());
    }

    @Test
    @DisplayName("zSetSnapshotPageRead 超过单页上限应快速失败，避免脚本退化成整表扫描阻塞 Redis")
    void snapshotPageReadShouldRejectOversizedPage() {
        RedisTemplateHelper helper = new RedisTemplateHelper(mock(StringRedisTemplate.class),
                mock(RedissonClient.class));

        assertThrows(IllegalArgumentException.class, () -> helper.zSetSnapshotPageRead("demo:key", 0,
                RedisTemplateHelper.MAX_SNAPSHOT_PAGE_SIZE));
    }

    @Test
    @DisplayName("zSetRemoveWithSnapshot：脚本返回 '0'（成员不存在）应为 false，返回 '1' 应为 true")
    void snapshotRemoveShouldParseScriptResult() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn("0");
        RedisTemplateHelper helper = new RedisTemplateHelper(redisTemplate, mock(RedissonClient.class));

        assertFalse(helper.zSetRemoveWithSnapshot("demo:key", "m1"));

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn("1");
        assertTrue(helper.zSetRemoveWithSnapshot("demo:key", "m1"));
    }

    @Test
    @DisplayName("zSetRemoveWithSnapshot 参数校验：空 baseKey / null member 应快速失败")
    void snapshotRemoveShouldValidateParameters() {
        RedisTemplateHelper helper = new RedisTemplateHelper(mock(StringRedisTemplate.class),
                mock(RedissonClient.class));

        assertThrows(IllegalArgumentException.class, () -> helper.zSetRemoveWithSnapshot("", "m1"));
        assertThrows(NullPointerException.class, () -> helper.zSetRemoveWithSnapshot("demo:key", null));
    }

    @Test
    @DisplayName("zSetAddWithSnapshot：field 必须与 member 一致，否则快照写了读不回也删不掉")
    void snapshotWriteShouldRejectDivergentField() {
        RedisTemplateHelper helper = new RedisTemplateHelper(mock(StringRedisTemplate.class),
                mock(RedissonClient.class));

        assertThrows(IllegalArgumentException.class, () -> helper.zSetAddWithSnapshot("demo:key", "m1", "other", 1.0,
                "{}", Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("zsetSumDiff 应解析 total1|total2|diff 返回值")
    void zsetSumDiffShouldParseResult() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList())).thenReturn("10|4|6");
        RedisCommandHelper helper = new RedisCommandHelper(redisTemplate);

        ZsetSumDiffResponse response = helper.zsetSumDiff("demo:spend", "demo:reward");

        assertEquals(10L, response.getFirstTotal());
        assertEquals(4L, response.getSecondTotal());
        assertEquals(6L, response.getDiff());
    }

    @Test
    @DisplayName("zsetSumDiff 脚本无结果时应显式失败，而不是返回全 null 响应")
    void zsetSumDiffShouldFailOnEmptyResult() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        RedisCommandHelper helper = new RedisCommandHelper(redisTemplate);

        assertThrows(IllegalStateException.class, () -> helper.zsetSumDiff("demo:spend", "demo:reward"));
    }

    @Test
    @DisplayName("zsetSumDiff key 为空时应快速失败")
    void zsetSumDiffShouldValidateKeys() {
        RedisCommandHelper helper = new RedisCommandHelper(mock(StringRedisTemplate.class));

        assertThrows(IllegalArgumentException.class, () -> helper.zsetSumDiff("", "demo:reward"));
        assertThrows(IllegalArgumentException.class, () -> helper.zsetSumDiff("demo:spend", " "));
    }
}
