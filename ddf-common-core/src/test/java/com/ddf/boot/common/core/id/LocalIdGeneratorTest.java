package com.ddf.boot.common.core.id;

import com.ddf.boot.common.core.config.GlobalProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link LocalIdGenerator} 深模块纯内存测试：节点配置动态生效与唯一性。
 */
class LocalIdGeneratorTest {

    @Test
    @DisplayName("应按 GlobalProperties 的 workerId 与 dataCenterId 实时生成雪花 ID，并感知配置更新")
    void shouldUseDynamicNodeCoordinatesFromGlobalProperties() {
        GlobalProperties props = new GlobalProperties();
        props.setSnowflakeWorkerId(3L);
        props.setSnowflakeDataCenterId(5L);
        LocalIdGenerator generator = new LocalIdGenerator(props);

        long id1 = generator.nextLongId();
        assertThat(extractWorkerId(id1)).isEqualTo(3L);
        assertThat(extractDataCenterId(id1)).isEqualTo(5L);

        // 模拟 @RefreshScope 变更节点坐标
        props.setSnowflakeWorkerId(7L);
        props.setSnowflakeDataCenterId(9L);
        long id2 = generator.nextLongId();
        assertThat(extractWorkerId(id2)).isEqualTo(7L);
        assertThat(extractDataCenterId(id2)).isEqualTo(9L);
        assertThat(id2).isNotEqualTo(id1);
    }

    @Test
    @DisplayName("显式坐标构造应生成递增 ID 与合规 UniqueId")
    void explicitCoordinatesShouldGenerateValidIds() {
        LocalIdGenerator generator = new LocalIdGenerator(2L, 4L);

        long first = generator.nextLongId();
        long second = generator.nextLongId();
        String uniqueId = generator.nextUniqueId();

        assertThat(second).isGreaterThan(first);
        assertThat(uniqueId).hasSizeGreaterThanOrEqualTo(50).matches("[0-9a-f]+");
    }

    private long extractWorkerId(long snowflakeId) {
        return (snowflakeId >> 12) & 0x1F;
    }

    private long extractDataCenterId(long snowflakeId) {
        return (snowflakeId >> 17) & 0x1F;
    }
}
