package com.ddf.common.ids.service.api.impl;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.exception.LengthZeroException;
import com.ddf.common.ids.service.exception.NoKeyException;
import com.ddf.common.ids.service.service.IDGen;
import com.ddf.common.ids.service.service.IdGenRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link IdsApiImpl} 参数校验与多发号器前置检查测试。
 */
class IdsApiImplTest {

    @Test
    void batchMethodsShouldRejectNullOrNonPositiveNumberBeforeUnboxing() {
        IDGen snowflake = mock(IDGen.class);
        when(snowflake.supportsKey()).thenReturn(false);

        IDGen segment = mock(IDGen.class);
        when(segment.supportsKey()).thenReturn(true);
        when(segment.supports("order")).thenReturn(true);

        IdsApiImpl api = new IdsApiImpl(new IdsProperties(), snowflake, new IdGenRegistry(List.of(segment)));

        for (Integer invalid : new Integer[]{null, 0, -1}) {
            assertThatThrownBy(() -> api.getSnowflakeIds(invalid)).isInstanceOf(LengthZeroException.class);
            assertThatThrownBy(() -> api.getSegmentIds("order", invalid)).isInstanceOf(LengthZeroException.class);
            assertThatThrownBy(() -> api.getMultiIds("order", invalid)).isInstanceOf(LengthZeroException.class);
        }

        verify(snowflake, never()).list(anyString(), anyInt());
        verify(segment, never()).list(anyString(), anyInt());
    }

    @Test
    void multiIdMethodsShouldCheckSnowflakeBeforeConsumingSegment() {
        IDGen segment = mock(IDGen.class);
        when(segment.supportsKey()).thenReturn(true);
        when(segment.supports("order")).thenReturn(true);

        // snowflakeIdGen 为 null 表示雪花模式未启用
        IdsApiImpl api = new IdsApiImpl(new IdsProperties(), null, new IdGenRegistry(List.of(segment)));

        assertThatThrownBy(() -> api.getMultiId("order"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.SNOWFLAKE_IS_DISABLED.getCode());

        assertThatThrownBy(() -> api.getMultiIds("order", 3))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.SNOWFLAKE_IS_DISABLED.getCode());

        verify(segment, never()).get(anyString());
        verify(segment, never()).list(anyString(), anyInt());
    }

    @Test
    void multiIdMethodsShouldRejectNullOrEmptyKeyWithNoKeyException() {
        IDGen snowflake = mock(IDGen.class);
        when(snowflake.supportsKey()).thenReturn(false);

        IDGen segment = mock(IDGen.class);
        when(segment.supportsKey()).thenReturn(true);

        IdsApiImpl api = new IdsApiImpl(new IdsProperties(), snowflake, new IdGenRegistry(List.of(segment)));

        for (String invalidKey : new String[]{null, ""}) {
            assertThatThrownBy(() -> api.getSegmentId(invalidKey)).isInstanceOf(NoKeyException.class);
            assertThatThrownBy(() -> api.getMultiId(invalidKey)).isInstanceOf(NoKeyException.class);
            assertThatThrownBy(() -> api.getMultiIds(invalidKey, 3)).isInstanceOf(NoKeyException.class);
        }

        verify(segment, never()).get(anyString());
        verify(segment, never()).list(anyString(), anyInt());
        verify(snowflake, never()).get(anyString());
        verify(snowflake, never()).list(anyString(), anyInt());
    }

    @Test
    void shouldEnforceMaxBatchSizeCheckSegmentOnGetDbAndNullCheckBeginTimestamp() {
        IDGen snowflake = mock(IDGen.class);
        when(snowflake.supportsKey()).thenReturn(false);

        IDGen segment = mock(IDGen.class);
        when(segment.supportsKey()).thenReturn(true);
        when(segment.supports("order")).thenReturn(true);

        IdsApiImpl api = new IdsApiImpl(new IdsProperties(), snowflake, new IdGenRegistry(List.of(segment)));
        int tooLarge = IdsApiImpl.MAX_BATCH_SIZE + 1;
        assertThatThrownBy(() -> api.getSnowflakeIds(tooLarge))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.BATCH_NUMBER_IS_VALID.getCode());
        assertThatThrownBy(() -> api.getSegmentIds("order", tooLarge))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.BATCH_NUMBER_IS_VALID.getCode());
        assertThatThrownBy(() -> api.getMultiIds("order", tooLarge))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.BATCH_NUMBER_IS_VALID.getCode());

        verify(snowflake, never()).list(anyString(), anyInt());
        verify(segment, never()).list(anyString(), anyInt());

        // 未启用号段模式时 getDb() 应触发 SEGMENT_IS_DISABLED
        IdsApiImpl disabledSegmentApi = new IdsApiImpl(new IdsProperties(), snowflake, new IdGenRegistry(List.of()));
        assertThatThrownBy(disabledSegmentApi::getDb)
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.SEGMENT_IS_DISABLED.getCode());

        // decodeSnowflakeId 应校验 beginTimestamp 非空
        IdsProperties nullTimestampProps = new IdsProperties();
        nullTimestampProps.setBeginTimestamp(null);
        IdsApiImpl nullTimestampApi = new IdsApiImpl(nullTimestampProps, snowflake, new IdGenRegistry(List.of()));
        assertThatThrownBy(() -> nullTimestampApi.decodeSnowflakeId("123456"))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("ids.beginTimestamp 不能为空");
    }
}
