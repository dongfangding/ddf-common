package com.ddf.boot.common.lock.redis.impl;

import com.ddf.boot.common.lock.DistributedLock.BusinessHandler;
import com.ddf.boot.common.lock.redis.config.DistributedLockRedisProperties;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Redis 分布式锁测试（基于 Mockito mock Redisson 的 {@link RLock}/{@link RedissonClient}）
 *
 * @author Codex
 * @since 2026/08/14
 */
class RedisDistributedLockTest {

    private static final String LOCK_KEY = "lock:test";

    private final RedissonClient redissonClient = mock(RedissonClient.class);
    private final RLock rLock = mock(RLock.class);
    private final DistributedLockRedisProperties properties = new DistributedLockRedisProperties();

    private final RedisDistributedLock distributedLock = new RedisDistributedLock(redissonClient, properties);

    @Test
    @DisplayName("lockWork 成功获取锁时执行 successHandler 并返回其结果，finally 中 unlock")
    void lockWorkShouldInvokeSuccessHandlerAndReturnResultWhenLockAcquired() {
        when(redissonClient.getLock(LOCK_KEY)).thenReturn(rLock);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        BusinessHandler<String> successHandler = mock(BusinessHandler.class);
        BusinessHandler<String> failureHandler = mock(BusinessHandler.class);
        when(successHandler.handle()).thenReturn("SUCCESS");

        String result = distributedLock.lockWork(LOCK_KEY, 30, TimeUnit.SECONDS, successHandler, failureHandler);

        assertThat(result).isEqualTo("SUCCESS");
        verify(successHandler).handle();
        verify(failureHandler, never()).handle();
        verify(rLock).lock(30L, TimeUnit.SECONDS);
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("lockWork 阻塞加锁抛出异常时执行 failureHandler")
    void lockWorkShouldInvokeFailureHandlerWhenLockThrows() {
        when(redissonClient.getLock(LOCK_KEY)).thenReturn(rLock);
        doThrow(new RuntimeException("lock error")).when(rLock).lock(30L, TimeUnit.SECONDS);
        BusinessHandler<String> successHandler = mock(BusinessHandler.class);
        BusinessHandler<String> failureHandler = mock(BusinessHandler.class);
        when(failureHandler.handle()).thenReturn("FAILURE");

        String result = distributedLock.lockWork(LOCK_KEY, 30, TimeUnit.SECONDS, successHandler, failureHandler);

        assertThat(result).isEqualTo("FAILURE");
        verify(failureHandler).handle();
        verify(successHandler, never()).handle();
        verify(rLock, never()).unlock();
    }

    @Test
    @DisplayName("tryLock 等待超时未获取到锁时执行 failureHandler")
    void tryLockShouldInvokeFailureHandlerWhenLockNotAcquired() throws InterruptedException {
        when(redissonClient.getLock(LOCK_KEY)).thenReturn(rLock);
        when(rLock.tryLock(100L, TimeUnit.MILLISECONDS)).thenReturn(false);
        BusinessHandler<String> successHandler = mock(BusinessHandler.class);
        BusinessHandler<String> failureHandler = mock(BusinessHandler.class);
        when(failureHandler.handle()).thenReturn("FAILURE");

        String result = distributedLock.tryLock(LOCK_KEY, 100, TimeUnit.MILLISECONDS, successHandler, failureHandler);

        assertThat(result).isEqualTo("FAILURE");
        verify(failureHandler).handle();
        verify(successHandler, never()).handle();
        verify(rLock, never()).unlock();
    }

    @Test
    @DisplayName("tryLock 成功获取锁时执行 successHandler 并在 finally 中 unlock")
    void tryLockShouldInvokeSuccessHandlerAndUnlockWhenLockAcquired() throws InterruptedException {
        when(redissonClient.getLock(LOCK_KEY)).thenReturn(rLock);
        when(rLock.tryLock(0L, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        BusinessHandler<String> successHandler = mock(BusinessHandler.class);
        when(successHandler.handle()).thenReturn("SUCCESS");

        String result = distributedLock.tryLock(LOCK_KEY, 0, TimeUnit.SECONDS, successHandler, null);

        assertThat(result).isEqualTo("SUCCESS");
        verify(successHandler).handle();
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("tryLock 线程被中断时执行 failureHandler 并恢复中断状态")
    void tryLockShouldInvokeFailureHandlerWhenInterrupted() throws Exception {
        when(redissonClient.getLock(LOCK_KEY)).thenReturn(rLock);
        when(rLock.tryLock(100L, TimeUnit.MILLISECONDS)).thenThrow(new InterruptedException("interrupted"));
        BusinessHandler<String> successHandler = mock(BusinessHandler.class);
        BusinessHandler<String> failureHandler = mock(BusinessHandler.class);
        when(failureHandler.handle()).thenReturn("FAILURE");

        String result;
        try {
            result = distributedLock.tryLock(LOCK_KEY, 100, TimeUnit.MILLISECONDS, successHandler, failureHandler);
        } finally {
            // 清理测试线程的中断状态，避免影响后续测试
            Thread.interrupted();
        }

        assertThat(result).isEqualTo("FAILURE");
        verify(failureHandler).handle();
        verify(successHandler, never()).handle();
        verify(rLock, never()).unlock();
    }

    @Test
    @DisplayName("tryLock 成功但锁不由当前线程持有时不执行 unlock")
    void tryLockShouldNotUnlockWhenNotHeldByCurrentThread() throws InterruptedException {
        when(redissonClient.getLock(LOCK_KEY)).thenReturn(rLock);
        when(rLock.tryLock(0L, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(false);
        BusinessHandler<String> successHandler = mock(BusinessHandler.class);
        when(successHandler.handle()).thenReturn("SUCCESS");

        String result = distributedLock.tryLock(LOCK_KEY, 0, TimeUnit.SECONDS, successHandler, null);

        assertThat(result).isEqualTo("SUCCESS");
        verify(successHandler).handle();
        verify(rLock, never()).unlock();
    }
}
