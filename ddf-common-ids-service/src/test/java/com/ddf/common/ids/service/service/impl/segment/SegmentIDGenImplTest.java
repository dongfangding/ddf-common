package com.ddf.common.ids.service.service.impl.segment;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.service.impl.segment.dao.IDAllocDao;
import com.ddf.common.ids.service.service.impl.segment.model.LeafAlloc;
import com.ddf.common.ids.service.service.impl.segment.model.SegmentBuffer;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SegmentIDGenImpl} 纯内存行为测试（无需真实数据库与定时线程）：验证号段加载、发号、supports(key) 与资源销毁。
 */
class SegmentIDGenImplTest {

    @Test
    void shouldLoadTagsGenerateSequentialIdsSupportKeyCheckAndDestroyCleanly() {
        IDAllocDao dao = mock(IDAllocDao.class);
        when(dao.getAllTags()).thenReturn(List.of("order"));
        AtomicLong maxId = new AtomicLong(1000L);
        when(dao.updateMaxIdAndGetLeafAlloc("order")).thenAnswer(inv -> {
            LeafAlloc alloc = new LeafAlloc();
            alloc.setKey("order");
            alloc.setStep(100);
            alloc.setMaxId(maxId.addAndGet(100));
            return alloc;
        });

        IdsProperties props = new IdsProperties();
        props.setSegmentEnable(true);
        SegmentIDGenImpl gen = new SegmentIDGenImpl(dao, props);
        // 构造器不执行 DB IO，init 前 supports 返回 false
        assertThat(gen.supports("order")).isFalse();

        assertThat(gen.init(false)).isTrue();
        try {
            assertThat(gen.supports("order")).isTrue();
            assertThat(gen.supports("unknown")).isFalse();

            String id1 = gen.get("order").getId();
            String id2 = gen.get("order").getId();
            assertThat(Long.parseLong(id2)).isEqualTo(Long.parseLong(id1) + 1);
            assertThat(gen.list("order", 3).getIdList()).hasSize(3).doesNotHaveDuplicates();
            assertThatThrownBy(() -> gen.get(null))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(IdsErrorCodeEnum.KEY_NOT_EXISTS.getCode());
        } finally {
            gen.destroy();
        }
    }

    @Test
    void initShouldBeIdempotentAndDestroyShouldResetInitOkImmediately() {
        IDAllocDao dao = mock(IDAllocDao.class);
        when(dao.getAllTags()).thenReturn(List.of("order"));

        IdsProperties props = new IdsProperties();
        props.setSegmentEnable(true);
        SegmentIDGenImpl gen = new SegmentIDGenImpl(dao, props);

        try {
            assertThat(gen.init(true)).isTrue();
            assertThat(gen.init(true)).isTrue();
            // 幂等保护：二次 init 不应重复触发 DB 查询与线程池重建
            verify(dao, times(1)).getAllTags();
            assertThat(gen.supports("order")).isTrue();
        } finally {
            gen.destroy();
        }

        // destroy 后立即标记 initOK=false，并拒绝再次 init()
        assertThat(gen.supports("order")).isFalse();
        assertThatThrownBy(() -> gen.get("order"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.ID_CACHE_INIT_FALSE.getCode());
        assertThatThrownBy(() -> gen.init(false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("destroyed");
    }

    @Test
    void initShouldFailFastWhenInitialDbQueryThrows() {
        IDAllocDao dao = mock(IDAllocDao.class);
        when(dao.getAllTags()).thenThrow(new IllegalStateException("db down"));

        IdsProperties props = new IdsProperties();
        props.setSegmentEnable(true);
        SegmentIDGenImpl gen = new SegmentIDGenImpl(dao, props);
        try {
            assertThatThrownBy(() -> gen.init(false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("db down");
            assertThat(gen.supports("order")).isFalse();
        } finally {
            gen.destroy();
        }
    }

    @Test
    void rejectedAsyncPrefetchShouldResetThreadRunningFlagInsteadOfDeadlocking() throws Exception {
        IDAllocDao dao = mock(IDAllocDao.class);
        when(dao.getAllTags()).thenReturn(List.of("order"));
        AtomicLong maxId = new AtomicLong(0L);
        when(dao.updateMaxIdAndGetLeafAlloc("order")).thenAnswer(inv -> {
            LeafAlloc alloc = new LeafAlloc();
            alloc.setKey("order");
            alloc.setStep(10);
            alloc.setMaxId(maxId.addAndGet(10));
            return alloc;
        });

        ExecutorService realAsyncExecutor = Executors.newSingleThreadExecutor();
        CountDownLatch prefetchDone = new CountDownLatch(1);
        ExecutorService rejectingOnceExecutor = mock(ExecutorService.class);
        AtomicInteger executeCount = new AtomicInteger(0);
        doAnswer(inv -> {
            if (executeCount.incrementAndGet() == 1) {
                throw new RejectedExecutionException("queue full");
            }
            Runnable task = inv.getArgument(0, Runnable.class);
            realAsyncExecutor.execute(() -> {
                try {
                    task.run();
                } finally {
                    prefetchDone.countDown();
                }
            });
            return null;
        }).when(rejectingOnceExecutor).execute(any(Runnable.class));

        IdsProperties props = new IdsProperties();
        props.setSegmentEnable(true);
        SegmentIDGenImpl gen = new SegmentIDGenImpl(dao, props, rejectingOnceExecutor);
        try {
            gen.init(false);
            // step=10，消费第 1 个 (value=0, idle=10 >= 9)，第 2 个 (value=1, idle=9 >= 9)，第 3 个时 idle=8 < 9 触发异步预取
            gen.get("order");
            gen.get("order");
            SegmentBuffer buffer = gen.getCache().get("order");
            assertThatThrownBy(() -> gen.get("order"))
                    .isInstanceOf(RejectedExecutionException.class);
            // 拒绝后 threadRunning 必须重置为 false，不得永久卡死
            assertThat(buffer.getThreadRunning().get()).isFalse();
            assertThat(buffer.isNextReady()).isFalse();

            // 下一次取号应能重新触发异步预取并成功就绪
            assertThat(gen.get("order").getId()).isNotBlank();
            assertThat(prefetchDone.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(buffer.isNextReady()).isTrue();
            assertThat(buffer.getThreadRunning().get()).isFalse();
        } finally {
            gen.destroy();
            realAsyncExecutor.shutdownNow();
        }
    }

    @Test
    void getShouldReuseSingleCacheLookupWithoutNpeWhenTagRemovedDuringInit() {
        IDAllocDao dao = mock(IDAllocDao.class);
        when(dao.getAllTags()).thenReturn(List.of("order"));

        IdsProperties props = new IdsProperties();
        props.setSegmentEnable(true);
        SegmentIDGenImpl gen = new SegmentIDGenImpl(dao, props);
        when(dao.updateMaxIdAndGetLeafAlloc("order")).thenAnswer(inv -> {
            // 模拟定时刷新线程在首次加载号段期间移除了 cache 中的 key
            gen.getCache().remove("order");
            LeafAlloc alloc = new LeafAlloc();
            alloc.setKey("order");
            alloc.setStep(10);
            alloc.setMaxId(10L);
            return alloc;
        });

        try {
            gen.init(false);
            assertThat(gen.get("order").getId()).isEqualTo("0");
        } finally {
            gen.destroy();
        }
    }
}
