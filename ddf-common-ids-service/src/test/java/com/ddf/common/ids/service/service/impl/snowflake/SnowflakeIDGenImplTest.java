package com.ddf.common.ids.service.service.impl.snowflake;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.common.ids.service.api.impl.IdsApiImpl;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.model.common.DecodeSnowflakeIdData;
import com.ddf.common.ids.service.model.common.ResultList;
import com.ddf.common.ids.service.service.IdGenRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.DisposableBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SnowflakeIDGenImpl} 纯内存行为测试（无需 ZooKeeper）：验证 workerId 编码、批量发号、解码往返与时钟回拨保护。
 */
class SnowflakeIDGenImplTest {

    @Test
    void shouldGenerateMonotonicIdsAndDecodeWorkerIdAccurately() {
        IdsProperties props = new IdsProperties();
        props.setBeginTimestamp(1_600_000_000_000L);
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        Clock mutableClock = mutableClock(now);

        SnowflakeIDGenImpl gen = new SnowflakeIDGenImpl(props, () -> 42L, mutableClock);
        assertThat(gen.init()).isTrue();
        assertThat(gen.getWorkerId()).isEqualTo(42L);
        assertThat(gen.supportsKey()).isFalse();

        String id1 = gen.get(null).getId();
        now.incrementAndGet();
        String id2 = gen.get(null).getId();
        assertThat(Long.parseLong(id2)).isGreaterThan(Long.parseLong(id1));

        IdsApiImpl api = new IdsApiImpl(props, gen, new IdGenRegistry(List.of()));
        DecodeSnowflakeIdData decoded = api.decodeSnowflakeId(id1);
        assertThat(decoded.getWorkerId()).isEqualTo(42L);
        assertThat(decoded.getOriginTimestamp()).isEqualTo(1_700_000_000_000L);

        ResultList batch = gen.list(null, 5);
        assertThat(batch.getIdList()).hasSize(5).doesNotHaveDuplicates();
    }

    @Test
    void shouldRejectLargeClockRollbackWithClockBackError() {
        IdsProperties props = new IdsProperties();
        props.setBeginTimestamp(1_600_000_000_000L);
        AtomicLong now = new AtomicLong(1_700_000_000_000L);

        SnowflakeIDGenImpl gen = new SnowflakeIDGenImpl(props, () -> 7L, mutableClock(now));
        gen.init();
        gen.get(null);

        // 回拨 20ms (>5ms) 应立即抛出 CLOCK_BACK
        now.addAndGet(-20L);
        assertThatThrownBy(() -> gen.get(null))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.CLOCK_BACK.getCode());
    }

    @Test
    void shouldFailFastWhenGetOrListCalledBeforeInit() {
        IdsProperties props = new IdsProperties();
        props.setBeginTimestamp(1_600_000_000_000L);
        AtomicLong now = new AtomicLong(1_700_000_000_000L);

        SnowflakeIDGenImpl gen = new SnowflakeIDGenImpl(props, () -> 15L, mutableClock(now));
        assertThatThrownBy(() -> gen.get(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialized");
        assertThatThrownBy(() -> gen.list(null, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialized");

        assertThat(gen.init()).isTrue();
        assertThat(gen.get(null).getId()).isNotBlank();
    }

    @Test
    void shouldRejectNullBeginTimestampInConstructor() {
        IdsProperties props = new IdsProperties();
        props.setBeginTimestamp(null);
        AtomicLong now = new AtomicLong(1_700_000_000_000L);

        assertThatThrownBy(() -> new SnowflakeIDGenImpl(props, () -> 1L, mutableClock(now)))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("ids.beginTimestamp 不能为空");
    }

    @Test
    void initShouldBeIdempotentListShouldRejectNonPositiveAndDestroyShouldReleaseOwnedAssignerOnly() {
        IdsProperties props = new IdsProperties();
        props.setBeginTimestamp(1_600_000_000_000L);
        AtomicLong now = new AtomicLong(1_700_000_000_000L);

        AtomicInteger assignCount = new AtomicInteger(0);
        AtomicInteger ownedDestroyCount = new AtomicInteger(0);
        DisposableWorkerIdAssigner ownedAssigner = new DisposableWorkerIdAssigner(assignCount, ownedDestroyCount);

        SnowflakeIDGenImpl ownedGen = new SnowflakeIDGenImpl(props, ownedAssigner, mutableClock(now), true);
        assertThat(ownedGen.init()).isTrue();
        assertThat(ownedGen.init()).isTrue();
        // 幂等初始化：只调用一次 assignWorkerId
        assertThat(assignCount.get()).isEqualTo(1);

        // list(key, length <= 0) 应抛出 BATCH_NUMBER_IS_VALID
        for (int invalidLength : new int[]{0, -1}) {
            assertThatThrownBy(() -> ownedGen.list(null, invalidLength))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(IdsErrorCodeEnum.BATCH_NUMBER_IS_VALID.getCode());
        }

        // 自建 assigner 在 destroy() 时会被释放，且 destroy 后不能再发号
        ownedGen.destroy();
        assertThat(ownedDestroyCount.get()).isEqualTo(1);
        assertThatThrownBy(() -> ownedGen.get(null))
                .isInstanceOf(IllegalStateException.class);

        // 外部注入的 assigner 不由 SnowflakeIDGenImpl 负责销毁
        AtomicInteger externalAssignCount = new AtomicInteger(0);
        AtomicInteger externalDestroyCount = new AtomicInteger(0);
        DisposableWorkerIdAssigner externalAssigner = new DisposableWorkerIdAssigner(externalAssignCount, externalDestroyCount);
        SnowflakeIDGenImpl externalGen = new SnowflakeIDGenImpl(props, externalAssigner, mutableClock(now));
        assertThat(externalGen.init()).isTrue();
        externalGen.destroy();
        assertThat(externalDestroyCount.get()).isZero();
    }

    private static final class DisposableWorkerIdAssigner implements WorkerIdAssigner, DisposableBean {
        private final AtomicInteger assignCount;
        private final AtomicInteger destroyCount;

        private DisposableWorkerIdAssigner(AtomicInteger assignCount, AtomicInteger destroyCount) {
            this.assignCount = assignCount;
            this.destroyCount = destroyCount;
        }

        @Override
        public long assignWorkerId() {
            assignCount.incrementAndGet();
            return 5L;
        }

        @Override
        public void destroy() {
            destroyCount.incrementAndGet();
        }
    }

    private Clock mutableClock(AtomicLong millis) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(millis.get());
            }

            @Override
            public long millis() {
                return millis.get();
            }
        };
    }
}
