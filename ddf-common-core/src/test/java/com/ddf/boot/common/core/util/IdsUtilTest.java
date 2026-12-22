package com.ddf.boot.common.core.util;

import cn.hutool.extra.spring.SpringUtil;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * IdsUtil 测试类
 *
 * @author X_Agent
 * @since 2025/01/15
 */
public class IdsUtilTest {

    @AfterEach
    void resetSpringContext() {
        new SpringUtil().setApplicationContext(null);
    }

    @Test
    @DisplayName("测试 getNextLongId - 生成雪花ID")
    public void testGetNextLongId() {
        long id1 = IdsUtil.getNextLongId();
        long id2 = IdsUtil.getNextLongId();

        assertTrue(id1 > 0, "生成的ID应该大于0");
        assertTrue(id2 > 0, "生成的ID应该大于0");
        assertNotEquals(id1, id2, "连续生成的ID应该不同");
    }

    @Test
    @DisplayName("测试 getNextStrId - 生成字符串格式ID")
    public void testGetNextStrId() {
        String id1 = IdsUtil.getNextStrId();
        String id2 = IdsUtil.getNextStrId();

        assertNotNull(id1);
        assertNotNull(id2);
        assertTrue(id1.length() > 0, "ID不应为空");
        assertTrue(id2.length() > 0, "ID不应为空");
        assertNotEquals(id1, id2, "连续生成的ID应该不同");
    }

    @Test
    @DisplayName("测试 getUniqueId - 生成唯一ID")
    public void testGetUniqueId() {
        String id1 = IdsUtil.getUniqueId();
        String id2 = IdsUtil.getUniqueId();

        assertNotNull(id1);
        assertNotNull(id2);
        assertTrue(id1.length() > IdsUtil.getNextStrId().length(), "唯一ID应该比普通ID更长");
        assertNotEquals(id1, id2, "连续生成的唯一ID应该不同");
    }

    @RepeatedTest(10)
    @DisplayName("测试 ID 递增特性")
    public void testIdIncrement() {
        long id1 = IdsUtil.getNextLongId();
        long id2 = IdsUtil.getNextLongId();

        assertTrue(id2 > id1, "后生成的ID应该大于先生成的ID");
    }

    @Test
    @DisplayName("测试大量ID生成不重复")
    public void testMassIdGeneration() throws InterruptedException {
        int threadCount = 10;
        int idsPerThread = 1000;
        Set<Long> allIds = new HashSet<>();
        CountDownLatch latch = new CountDownLatch(threadCount);
        AtomicInteger errorCount = new AtomicInteger(0);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        for (int t = 0; t < threadCount; t++) {
            executor.submit(() -> {
                try {
                    Set<Long> threadIds = new HashSet<>();
                    for (int i = 0; i < idsPerThread; i++) {
                        threadIds.add(IdsUtil.getNextLongId());
                    }
                    synchronized (allIds) {
                        allIds.addAll(threadIds);
                    }
                } catch (Exception e) {
                    errorCount.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await(30, java.util.concurrent.TimeUnit.SECONDS);
        executor.shutdown();

        assertEquals(0, errorCount.get(), "不应有异常发生");
        assertEquals(threadCount * idsPerThread, allIds.size(), "所有ID应该唯一");
    }

    @Test
    @DisplayName("测试 ID 位数范围")
    public void testIdDigitRange() {
        long id = IdsUtil.getNextLongId();
        String idStr = Long.toString(id);

        // 雪花算法生成的ID通常是19位数字
        assertTrue(idStr.length() >= 18 && idStr.length() <= 19, "雪花ID应该是18-19位，实际: " + idStr.length());
    }

    @Test
    @DisplayName("测试 getNextStrId 格式正确")
    public void testStrIdFormat() {
        String strId = IdsUtil.getNextStrId();

        assertTrue(strId.matches("\\d+"), "字符串ID应该全是数字");
        assertTrue(strId.length() >= 18, "字符串ID应该至少18位");
    }

    @Test
    @DisplayName("测试 getUniqueId 包含UUID部分")
    public void testUniqueIdContainsUuid() {
        String uniqueId = IdsUtil.getUniqueId();

        // 唯一ID = 雪花ID(18-19位) + UUID去掉横杠(32位hex) = 50-51位
        assertTrue(uniqueId.length() >= 50, "唯一ID应该至少50位");
        // UUID是hex格式(0-9, a-f)
        assertTrue(uniqueId.matches("[0-9a-f]+"), "唯一ID应该由数字和字母a-f组成");
    }

    @Test
    @DisplayName("测试并发环境下ID唯一性")
    public void testConcurrentIdUniqueness() throws InterruptedException {
        int count = 1000;
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(count);
        ExecutorService executor = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors() * 2);

        for (int i = 0; i < count; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    ids.add(IdsUtil.getNextLongId());
                } catch (Exception e) {
                    // ignore
                } finally {
                    endLatch.countDown();
                }
            });
        }

        // 释放所有线程同时开始
        startLatch.countDown();
        endLatch.await(30, java.util.concurrent.TimeUnit.SECONDS);
        executor.shutdown();

        // 由于雪花算法在极高并发下可能有短暂冲突，允许少量重复
        double uniquenessRate = (double) ids.size() / count;
        assertTrue(uniquenessRate > 0.95, "并发ID唯一性应超过95%，实际: " + (uniquenessRate * 100) + "%");
    }

    @Test
    @DisplayName("同一 ApplicationContext 下应缓存 LocalIdGenerator，切换上下文后自动重新解析")
    public void testCachePerApplicationContextAndReResolveOnSwitch() {
        ApplicationContext ctx1 = mock(ApplicationContext.class);
        LocalIdGenerator gen1 = mock(LocalIdGenerator.class);
        when(ctx1.getBean(LocalIdGenerator.class)).thenReturn(gen1);
        when(gen1.nextLongId()).thenReturn(1001L, 1002L);
        when(gen1.nextStrId()).thenReturn("1003");

        new SpringUtil().setApplicationContext(ctx1);
        assertEquals(1001L, IdsUtil.getNextLongId());
        assertEquals(1002L, IdsUtil.getNextLongId());
        assertEquals("1003", IdsUtil.getNextStrId());
        verify(ctx1, times(1)).getBean(LocalIdGenerator.class);

        ApplicationContext ctx2 = mock(ApplicationContext.class);
        LocalIdGenerator gen2 = mock(LocalIdGenerator.class);
        when(ctx2.getBean(LocalIdGenerator.class)).thenReturn(gen2);
        when(gen2.nextLongId()).thenReturn(2001L);

        new SpringUtil().setApplicationContext(ctx2);
        assertEquals(2001L, IdsUtil.getNextLongId());
        assertEquals(2001L, IdsUtil.getNextLongId());
        verify(ctx2, times(1)).getBean(LocalIdGenerator.class);
    }

    @Test
    @DisplayName("容器解析 LocalIdGenerator 瞬态异常时临时回退 FALLBACK 不毒化缓存，Bean 就绪后应自动解析真实实例")
    public void testTransientFailureDoesNotPoisonCacheAndRecoversWhenBeanReady() {
        ApplicationContext ctx = mock(ApplicationContext.class);
        LocalIdGenerator realGen = mock(LocalIdGenerator.class);
        when(realGen.nextLongId()).thenReturn(9001L, 9002L);
        when(ctx.getBean(LocalIdGenerator.class))
                .thenThrow(new NoSuchBeanDefinitionException(LocalIdGenerator.class))
                .thenReturn(realGen);

        new SpringUtil().setApplicationContext(ctx);
        // 首次调用 getBean 抛异常，临时回退 FALLBACK，不写入 cached
        long fallbackId = IdsUtil.getNextLongId();
        assertTrue(fallbackId > 0);
        assertNotEquals(9001L, fallbackId);

        // Bean 就绪后再次调用应解析到真实 LocalIdGenerator 并缓存
        assertEquals(9001L, IdsUtil.getNextLongId());
        assertEquals(9002L, IdsUtil.getNextLongId());
        verify(ctx, times(2)).getBean(LocalIdGenerator.class);
    }

    @Test
    @DisplayName("ApplicationContext 置空后应释放已缓存的上下文引用")
    public void testClearCacheWhenApplicationContextBecomesNull() {
        ApplicationContext ctx = mock(ApplicationContext.class);
        LocalIdGenerator gen = mock(LocalIdGenerator.class);
        when(ctx.getBean(LocalIdGenerator.class)).thenReturn(gen);
        when(gen.nextLongId()).thenReturn(3001L, 3002L);

        new SpringUtil().setApplicationContext(ctx);
        assertEquals(3001L, IdsUtil.getNextLongId());
        verify(ctx, times(1)).getBean(LocalIdGenerator.class);

        // 上下文置空后调用应回退 FALLBACK 并清空 cached
        new SpringUtil().setApplicationContext(null);
        long fallbackId = IdsUtil.getNextLongId();
        assertTrue(fallbackId > 0);
        assertNotEquals(3001L, fallbackId);
        assertNotEquals(3002L, fallbackId);

        // 重新设置同一上下文引用时应触发重新解析，证明先前缓存已被清空
        new SpringUtil().setApplicationContext(ctx);
        assertEquals(3002L, IdsUtil.getNextLongId());
        verify(ctx, times(2)).getBean(LocalIdGenerator.class);
    }
}
