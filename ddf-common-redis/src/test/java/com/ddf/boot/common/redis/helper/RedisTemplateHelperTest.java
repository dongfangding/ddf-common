package com.ddf.boot.common.redis.helper;

import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.redis.request.LeakyBucketRateLimitRequest;
import com.ddf.boot.common.redis.request.RateLimitRequest;
import com.ddf.boot.common.redis.request.ZRevRangeBizRankingElementQuery;
import com.ddf.boot.common.redis.request.ZRevRangeBizRankingQuery;
import com.ddf.boot.common.redis.request.ZSetAddDoubleWithMaxCheckCommand;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Date;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateLimiterConfig;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RedisTemplateHelper 测试
 *
 * @author Codex
 * @since 2026/04/20
 */
class RedisTemplateHelperTest {

    @Test
    @DisplayName("incrementKeyExpire 应解析脚本返回值")
    void shouldParseIncrementKeyExpireResult() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(stringRedisTemplate.execute(any(), anyList(), eq("1"), eq("60"))).thenReturn("3");

        Long result = helper.incrementKeyExpire("demo:key", 60L);

        assertEquals(3L, result);
        verify(stringRedisTemplate).execute(any(), anyList(), eq("1"), eq("60"));
    }

    @Test
    @DisplayName("incrementKeyExpireAt 应校验过期时间并解析结果")
    void shouldValidateExpireAtAndParseResult() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);
        Date expireAt = new Date(System.currentTimeMillis() + 30_000L);

        when(stringRedisTemplate.execute(any(), anyList(), eq("1"),
                eq(String.valueOf(expireAt.getTime() / 1000)))).thenReturn("5");

        Long result = helper.incrementKeyExpireAt("demo:key", expireAt);

        assertEquals(5L, result);
        verify(stringRedisTemplate).execute(any(), anyList(), eq("1"), eq(String.valueOf(expireAt.getTime() / 1000)));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> helper.incrementKeyExpireAt("demo:key", new Date(System.currentTimeMillis() - 1_000L)));
        assertEquals("过期时间不能早于当前时间", exception.getMessage());
    }

    @Test
    @DisplayName("stringIncrWithLimitCheckException 在限流时应抛出业务异常")
    void shouldThrowBusinessExceptionWhenStringIncrHitsLimit() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(stringRedisTemplate.execute(any(), anyList(), eq("1"), eq("5"), eq("30"))).thenReturn(
                "{\"limited\":true,\"currentCount\":5,\"maxCount\":5}");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> helper.stringIncrWithLimitCheckException("demo:key", 1L, 5L, 30L, () -> "never",
                        BaseErrorCallbackCode.REQUEST_TOO_MANY));

        assertEquals(BaseErrorCallbackCode.REQUEST_TOO_MANY.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("stringIncrWithLimitCheckException 未限流时应执行 supplier")
    void shouldReturnSupplierResultWhenStringIncrDoesNotHitLimit() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(stringRedisTemplate.execute(any(), anyList(), eq("1"), eq("5"), eq("30"))).thenReturn(
                "{\"limited\":false,\"currentCount\":3,\"maxCount\":5}");

        Supplier<String> supplier = () -> "passed";
        String result = helper.stringIncrWithLimitCheckException("demo:key", 1L, 5L, 30L, supplier,
                BaseErrorCallbackCode.REQUEST_TOO_MANY);

        assertEquals("passed", result);
    }

    @Test
    @DisplayName("stringTtlIncrWithLimit 应兼容空返回与满额返回")
    void shouldParseStringTtlIncrWithLimitResult() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(stringRedisTemplate.execute(any(), anyList(), eq("10"), eq("60"))).thenReturn("");

        assertEquals(0, helper.stringTtlIncrWithLimit("demo:key", 10, 60).getTtl());
        assertFalse(helper.stringTtlIncrWithLimit("demo:key", 10, 60).isFull());

        when(stringRedisTemplate.execute(any(), anyList(), eq("15"), eq("60"))).thenReturn("1-45");

        assertTrue(helper.stringTtlIncrWithLimit("demo:key", 15, 60).isFull());
        assertEquals(45, helper.stringTtlIncrWithLimit("demo:key", 15, 60).getTtl());
    }

    @Test
    @DisplayName(
            "zset 业务查询与写入应校验 scoreFactory（拒绝 null/0/负数/非10倍数）及必填字段并抛 IllegalArgumentException")
    void shouldValidateScoreFactoryForBizRankingOperations() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        // 校验 null / 0 / -10 / 3 均被拒绝
        for (Integer invalidFactor : new Integer[] {null, 0, -10, 3}) {
            ZSetAddDoubleWithMaxCheckCommand addCommand = new ZSetAddDoubleWithMaxCheckCommand();
            addCommand.setRankingKey("rank:1");
            addCommand.setElement("u1");
            addCommand.setScore(BigDecimal.ONE);
            addCommand.setScoreFactory(invalidFactor);

            IllegalArgumentException addException = assertThrows(IllegalArgumentException.class,
                    () -> helper.zSetAddWithMaxCheckSupportBiz(addCommand));
            assertEquals("scoreFactory must be a positive multiple of 10 or 1", addException.getMessage());

            IllegalArgumentException delException = assertThrows(IllegalArgumentException.class,
                    () -> helper.zSetDeleteWithMaxScoreCheck(addCommand));
            assertEquals("scoreFactory must be a positive multiple of 10 or 1", delException.getMessage());
        }

        // 缺失 rankingKey / element / score 应抛 IllegalArgumentException 而非 NPE
        ZSetAddDoubleWithMaxCheckCommand missingScore = new ZSetAddDoubleWithMaxCheckCommand();
        missingScore.setRankingKey("rank:1");
        missingScore.setElement("u1");
        missingScore.setScoreFactory(10);
        assertThrows(IllegalArgumentException.class, () -> helper.zSetAddWithMaxCheckSupportBiz(missingScore));

        ZRevRangeBizRankingQuery query = new ZRevRangeBizRankingQuery();
        query.setRankingKey("rank:1");
        query.setScoreFactory(6);
        IllegalArgumentException queryException = assertThrows(IllegalArgumentException.class,
                () -> helper.zSetRevRangeBizRankingQuery(query));
        assertEquals("scoreFactory must be a positive multiple of 10 or 1", queryException.getMessage());

        ZRevRangeBizRankingElementQuery elemQuery = new ZRevRangeBizRankingElementQuery();
        elemQuery.setRankingKey("rank:1");
        elemQuery.setElement("u1");
        elemQuery.setScoreFactory(0);
        assertThrows(IllegalArgumentException.class, () -> helper.zSetRevRangeBizRankingQueryElement(elemQuery));
    }

    @Test
    @DisplayName("calcPointScoreByTime 应返回递减小数分值")
    void shouldCalculatePointScoreByTime() {
        BigDecimal result = RedisTemplateHelper.calcPointScoreByTime(12345L);

        assertEquals(new BigDecimal("0.87655"), result.stripTrailingZeros());
    }

    @Test
    @DisplayName("leakyBucketRateLimitAcquire 首次初始化成功时应使用 4 参 trySetRate 并按 permits 放行")
    void shouldAcquireWhenLeakyBucketInitializedFirstTime() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RRateLimiter limiter = org.mockito.Mockito.mock(RRateLimiter.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(redissonClient.getRateLimiter("rate_limit:api:sms")).thenReturn(limiter);
        when(limiter.trySetRate(RateType.OVERALL, 5L, Duration.ofSeconds(10L), Duration.ofSeconds(60L))).thenReturn(
                true);
        when(limiter.tryAcquire(1L)).thenReturn(true);

        LeakyBucketRateLimitRequest request = LeakyBucketRateLimitRequest.builder()
                .key("api:sms")
                .rate(5L)
                .rateIntervalSeconds(10L)
                .build();

        assertTrue(helper.leakyBucketRateLimitAcquire(request));
        verify(limiter, never()).getConfig();
        verify(limiter, never()).setRate(any(RateType.class), anyLong(), any(Duration.class), any(Duration.class));
        verify(limiter).tryAcquire(1L);
        verify(limiter, never()).expire(any(Duration.class));
    }

    @Test
    @DisplayName("leakyBucketRateLimitAcquire 后续请求配置未变时不应拒绝也不应重复 setRate")
    void shouldAcquireWithoutResetWhenLeakyBucketAlreadyInitializedWithSameConfig() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RRateLimiter limiter = org.mockito.Mockito.mock(RRateLimiter.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(redissonClient.getRateLimiter("app:api:order")).thenReturn(limiter);
        when(limiter.trySetRate(RateType.OVERALL, 10L, Duration.ofSeconds(45L), Duration.ofSeconds(90L))).thenReturn(
                false);
        when(limiter.getConfig()).thenReturn(new RateLimiterConfig(RateType.OVERALL, 45_000L, 10L));
        when(limiter.tryAcquire(1L)).thenReturn(true, false);

        LeakyBucketRateLimitRequest request = LeakyBucketRateLimitRequest.builder()
                .key("app:api:order")
                .rate(10L)
                .rateIntervalSeconds(45L)
                .ignorePrefix(true)
                .build();

        assertTrue(helper.leakyBucketRateLimitAcquire(request));
        assertFalse(helper.leakyBucketRateLimitAcquire(request));
        // 首次核验配置匹配后命中本地快照缓存，第二次请求不再重复调用 trySetRate / getConfig
        verify(limiter, org.mockito.Mockito.times(1)).trySetRate(RateType.OVERALL, 10L, Duration.ofSeconds(45L),
                Duration.ofSeconds(90L));
        verify(limiter, org.mockito.Mockito.times(1)).getConfig();
        verify(limiter, never()).setRate(any(RateType.class), anyLong(), any(Duration.class), any(Duration.class));
        verify(limiter, org.mockito.Mockito.times(2)).tryAcquire(1L);
        verify(limiter, never()).expire(any(Duration.class));
    }

    @Test
    @DisplayName("leakyBucketRateLimitAcquire 配置变更或配置为空时应调用 4 参 setRate 更新后放行")
    void shouldUpdateRateWhenLeakyBucketConfigChangedOrNull() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RRateLimiter limiter1 = org.mockito.Mockito.mock(RRateLimiter.class);
        RRateLimiter limiter2 = org.mockito.Mockito.mock(RRateLimiter.class);
        RRateLimiter limiter3 = org.mockito.Mockito.mock(RRateLimiter.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(redissonClient.getRateLimiter("app:api:pay:1")).thenReturn(limiter1);
        when(redissonClient.getRateLimiter("app:api:pay:2")).thenReturn(limiter2);
        when(redissonClient.getRateLimiter("app:api:pay:3")).thenReturn(limiter3);

        for (RRateLimiter l : new RRateLimiter[] {limiter1, limiter2, limiter3}) {
            when(l.trySetRate(RateType.OVERALL, 20L, Duration.ofSeconds(30L), Duration.ofSeconds(60L))).thenReturn(
                    false);
            when(l.tryAcquire(1L)).thenReturn(true);
        }
        when(limiter1.getConfig()).thenReturn(new RateLimiterConfig(RateType.OVERALL, 30_000L, 10L));
        when(limiter2.getConfig()).thenReturn(new RateLimiterConfig(RateType.OVERALL, 10_000L, 20L));
        when(limiter3.getConfig()).thenReturn(null);

        assertTrue(helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder().key("app:api:pay:1").rate(
                20L).rateIntervalSeconds(30L).ignorePrefix(true).build()));
        assertTrue(helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder().key("app:api:pay:2").rate(
                20L).rateIntervalSeconds(30L).ignorePrefix(true).build()));
        assertTrue(helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder().key("app:api:pay:3").rate(
                20L).rateIntervalSeconds(30L).ignorePrefix(true).build()));

        // 同 key 后续动态调整 rate，应立刻穿透本地快照触发重新同步
        when(limiter1.trySetRate(RateType.OVERALL, 40L, Duration.ofSeconds(30L), Duration.ofSeconds(60L))).thenReturn(
                false);
        when(limiter1.getConfig()).thenReturn(new RateLimiterConfig(RateType.OVERALL, 30_000L, 20L));
        assertTrue(helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder().key("app:api:pay:1").rate(
                40L).rateIntervalSeconds(30L).ignorePrefix(true).build()));

        verify(limiter1).setRate(RateType.OVERALL, 20L, Duration.ofSeconds(30L), Duration.ofSeconds(60L));
        verify(limiter1).setRate(RateType.OVERALL, 40L, Duration.ofSeconds(30L), Duration.ofSeconds(60L));
        verify(limiter2).setRate(RateType.OVERALL, 20L, Duration.ofSeconds(30L), Duration.ofSeconds(60L));
        verify(limiter3).setRate(RateType.OVERALL, 20L, Duration.ofSeconds(30L), Duration.ofSeconds(60L));
    }

    @Test
    @DisplayName("leakyBucketRateLimitAcquire 支持一次获取多个 permits")
    void shouldAcquireMultiplePermits() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RRateLimiter limiter = org.mockito.Mockito.mock(RRateLimiter.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        when(redissonClient.getRateLimiter("app:api:batch")).thenReturn(limiter);
        when(limiter.trySetRate(RateType.OVERALL, 10L, Duration.ofSeconds(10L), Duration.ofSeconds(60L))).thenReturn(
                true);
        when(limiter.tryAcquire(4L)).thenReturn(true);

        LeakyBucketRateLimitRequest request = LeakyBucketRateLimitRequest.builder()
                .key("app:api:batch")
                .rate(10L)
                .rateIntervalSeconds(10L)
                .permits(4L)
                .ignorePrefix(true)
                .build();

        assertTrue(helper.leakyBucketRateLimitAcquire(request));
        verify(limiter).tryAcquire(4L);
    }

    @Test
    @DisplayName("leakyBucketRateLimitAcquire 超大 intervalSeconds 不应发生 long 或 Duration.toMillis 溢出")
    void shouldNotOverflowKeepAliveTimeOnHugeRateIntervalSeconds() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RRateLimiter limiter = org.mockito.Mockito.mock(RRateLimiter.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        long maxSafeSeconds = Long.MAX_VALUE / 2000L;
        Duration expectedSafeDuration = Duration.ofSeconds(maxSafeSeconds);
        when(redissonClient.getRateLimiter("app:api:huge")).thenReturn(limiter);
        when(limiter.trySetRate(RateType.OVERALL, 5L, expectedSafeDuration, expectedSafeDuration)).thenReturn(false);
        when(limiter.getConfig()).thenReturn(
                new RateLimiterConfig(RateType.OVERALL, expectedSafeDuration.toMillis(), 5L));
        when(limiter.tryAcquire(1L)).thenReturn(true);

        LeakyBucketRateLimitRequest request = LeakyBucketRateLimitRequest.builder()
                .key("app:api:huge")
                .rate(5L)
                .rateIntervalSeconds(Long.MAX_VALUE)
                .ignorePrefix(true)
                .build();

        assertTrue(helper.leakyBucketRateLimitAcquire(request));
        verify(limiter).trySetRate(RateType.OVERALL, 5L, expectedSafeDuration, expectedSafeDuration);
        verify(limiter, never()).setRate(any(RateType.class), anyLong(), any(Duration.class), any(Duration.class));
        verify(limiter).tryAcquire(1L);
    }

    @Test
    @DisplayName("leakyBucketRateLimitAcquire 在 tryAcquire 报 RateLimiter is not initialized 时应重建并重试一次")
    void shouldReinitializeAndRetryWhenRateLimiterNotInitialized() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RRateLimiter limiter = org.mockito.Mockito.mock(RRateLimiter.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        Duration rateInterval = Duration.ofSeconds(20L);
        Duration keepAliveTime = Duration.ofSeconds(60L);
        when(redissonClient.getRateLimiter("app:api:retry")).thenReturn(limiter);
        when(limiter.trySetRate(RateType.OVERALL, 5L, rateInterval, keepAliveTime)).thenReturn(true);
        when(limiter.tryAcquire(2L)).thenThrow(new RedisException("ERR RateLimiter is not initialized")).thenReturn(
                true);

        LeakyBucketRateLimitRequest request = LeakyBucketRateLimitRequest.builder()
                .key("app:api:retry")
                .rate(5L)
                .rateIntervalSeconds(20L)
                .permits(2L)
                .ignorePrefix(true)
                .build();

        assertTrue(helper.leakyBucketRateLimitAcquire(request));
        verify(limiter, org.mockito.Mockito.times(2)).trySetRate(RateType.OVERALL, 5L, rateInterval, keepAliveTime);
        verify(limiter, org.mockito.Mockito.times(2)).tryAcquire(2L);

        // 非未初始化类 RedisException 应直接抛出，不重试
        RRateLimiter failingLimiter = org.mockito.Mockito.mock(RRateLimiter.class);
        when(redissonClient.getRateLimiter("app:api:other-err")).thenReturn(failingLimiter);
        when(failingLimiter.trySetRate(RateType.OVERALL, 5L, rateInterval, keepAliveTime)).thenReturn(true);
        when(failingLimiter.tryAcquire(1L)).thenThrow(new RedisException("ERR connection reset"));

        LeakyBucketRateLimitRequest otherRequest = LeakyBucketRateLimitRequest.builder().key("app:api:other-err").rate(
                5L).rateIntervalSeconds(20L).ignorePrefix(true).build();
        assertThrows(RedisException.class, () -> helper.leakyBucketRateLimitAcquire(otherRequest));
        verify(failingLimiter, org.mockito.Mockito.times(1)).trySetRate(RateType.OVERALL, 5L, rateInterval,
                keepAliveTime);
    }

    @Test
    @DisplayName(
            "leakyBucketRateLimitAcquire 与 tokenBucketRateLimitAcquire 非法参数（含默认前缀空 key）均统一抛 IllegalArgumentException")
    void shouldRejectInvalidLeakyBucketRequestParameters() {
        StringRedisTemplate stringRedisTemplate = org.mockito.Mockito.mock(StringRedisTemplate.class);
        RedissonClient redissonClient = org.mockito.Mockito.mock(RedissonClient.class);
        RedisTemplateHelper helper = new RedisTemplateHelper(stringRedisTemplate, redissonClient);

        assertThrows(IllegalArgumentException.class, () -> helper.leakyBucketRateLimitAcquire(null));
        // ignorePrefix=false 时 null/空白 key 不得被拼成 "rate_limit:null" 绕过校验
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder()
                        .key(null)
                        .rate(5L)
                        .rateIntervalSeconds(10L)
                        .build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder()
                        .key("   ")
                        .rate(5L)
                        .rateIntervalSeconds(10L)
                        .build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder().key(null).ignorePrefix(
                        true).rate(5L).rateIntervalSeconds(10L).build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder().key("   ").ignorePrefix(
                        true).rate(5L).rateIntervalSeconds(10L).build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder()
                        .key("k")
                        .rate(0L)
                        .rateIntervalSeconds(10L)
                        .build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder()
                        .key("k")
                        .rate(5L)
                        .rateIntervalSeconds(0L)
                        .build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder()
                        .key("k")
                        .rate(5L)
                        .rateIntervalSeconds(10L)
                        .permits(0L)
                        .build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.leakyBucketRateLimitAcquire(LeakyBucketRateLimitRequest.builder()
                        .key("k")
                        .rate(5L)
                        .rateIntervalSeconds(10L)
                        .permits(6L)
                        .build()));

        // tokenBucketRateLimitAcquire 同样统一校验 null / 空白 key（含默认前缀）/ 非正 max 与 rate
        assertThrows(IllegalArgumentException.class, () -> helper.tokenBucketRateLimitAcquire(null));
        assertThrows(IllegalArgumentException.class,
                () -> helper.tokenBucketRateLimitAcquire(RateLimitRequest.builder().key(null).max(10).rate(5).build()));
        assertThrows(IllegalArgumentException.class, () -> helper.tokenBucketRateLimitAcquire(RateLimitRequest.builder()
                .key("   ")
                .max(10)
                .rate(5)
                .build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.tokenBucketRateLimitAcquire(RateLimitRequest.builder().key("k").max(0).rate(5).build()));
        assertThrows(IllegalArgumentException.class,
                () -> helper.tokenBucketRateLimitAcquire(RateLimitRequest.builder().key("k").max(10).rate(0).build()));
    }
}
