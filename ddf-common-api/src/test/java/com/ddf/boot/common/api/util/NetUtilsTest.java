package com.ddf.boot.common.api.util;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link NetUtils} 单元测试。
 */
class NetUtilsTest {

    @AfterEach
    void resetResolver() {
        NetUtils.resetForTest();
    }

    @Test
    void shouldReturnCachedLocalHostAddress() {
        String first = NetUtils.getLocalHostAddress();
        String second = NetUtils.getLocalHostAddress();
        assertNotNull(first);
        assertFalse(first.isBlank());
        assertSame(first, second);
    }

    @Test
    void shouldFormatLocalAddressWithPort() {
        String expected = NetUtils.getLocalHostAddress() + ":8080";
        assertEquals(expected, NetUtils.getLocalAddress(8080));
    }

    @Test
    void shouldRespectFallbackOnlyWhenUnknown() {
        String resolved = NetUtils.getLocalHostAddress("fallback");
        if (NetUtils.UNKNOWN_HOST.equals(NetUtils.getLocalHostAddress())) {
            assertEquals("fallback", resolved);
        } else {
            assertEquals(NetUtils.getLocalHostAddress(), resolved);
        }
    }

    @Test
    void shouldNotCacheUnknownAndSelfHealOnSubsequentResolve() {
        AtomicInteger attempts = new AtomicInteger();
        NetUtils.setFailureCooldownNanosForTest(0L);
        NetUtils.setHostResolverForTest(() -> {
            int count = attempts.incrementAndGet();
            if (count == 1) {
                return NetUtils.UNKNOWN_HOST;
            }
            if (count == 2) {
                return " ";
            }
            return "10.20.30.40";
        });

        // 前两次解析失败（unknown / 空白）均不固化缓存，应返回 unknown 或 fallback
        assertEquals(NetUtils.UNKNOWN_HOST, NetUtils.getLocalHostAddress());
        assertEquals("fallback-host", NetUtils.getLocalHostAddress("fallback-host"));
        assertEquals(2, attempts.get());

        // 第 3 次解析出有效地址后固化缓存，后续调用不再重复解析
        String recovered = NetUtils.getLocalHostAddress();
        assertEquals("10.20.30.40", recovered);
        assertSame(recovered, NetUtils.getLocalHostAddress());
        assertEquals("10.20.30.40", NetUtils.getLocalHostAddress("fallback-host"));
        assertEquals("10.20.30.40:8080", NetUtils.getLocalAddress(8080));
        assertEquals(3, attempts.get());
    }

    @Test
    void shouldThrottleRetriesDuringFailureCooldownAndRecoverAfterCooldown() {
        AtomicInteger attempts = new AtomicInteger();
        NetUtils.setFailureCooldownNanosForTest(java.util.concurrent.TimeUnit.SECONDS.toNanos(60));
        NetUtils.setHostResolverForTest(() -> {
            int count = attempts.incrementAndGet();
            return count == 1 ? NetUtils.UNKNOWN_HOST : "10.20.30.50";
        });

        // 首次失败后进入冷却期，冷却期内重复调用直接返回 unknown 不触发底层重试
        assertEquals(NetUtils.UNKNOWN_HOST, NetUtils.getLocalHostAddress());
        assertEquals(NetUtils.UNKNOWN_HOST, NetUtils.getLocalHostAddress());
        assertEquals("fallback", NetUtils.getLocalHostAddress("fallback"));
        assertEquals(1, attempts.get());

        // 冷却期结束后允许再次尝试并成功固化
        NetUtils.setFailureCooldownNanosForTest(0L);
        assertEquals("10.20.30.50", NetUtils.getLocalHostAddress());
        assertEquals(2, attempts.get());
    }
}
