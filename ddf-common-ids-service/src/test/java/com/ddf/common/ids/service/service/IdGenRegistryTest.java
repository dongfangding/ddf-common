package com.ddf.common.ids.service.service;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.common.ids.service.exception.IdsErrorCodeEnum;
import com.ddf.common.ids.service.model.common.Result;
import com.ddf.common.ids.service.model.common.ResultList;
import com.ddf.common.ids.service.model.common.Status;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link IdGenRegistry} 行为测试：过滤 keyless 实现，按 {@link IDGen#supports(String)} 路由防止短路。
 */
class IdGenRegistryTest {

    @Test
    @DisplayName("应按 supports(key) 精确路由到自定义策略，不被前序 SegmentIDGen 抛异常短路")
    void shouldRouteBySupportsKeyWithoutShortCircuitingCustomStrategy() {
        IDGen snowflake = mock(IDGen.class);
        when(snowflake.supportsKey()).thenReturn(false);

        IDGen segment = mock(IDGen.class);
        when(segment.supportsKey()).thenReturn(true);
        when(segment.supports("custom-biz")).thenReturn(false);
        when(segment.supports("order")).thenReturn(true);
        when(segment.get("order")).thenReturn(new Result("1001", Status.SUCCESS));
        when(segment.get("custom-biz")).thenThrow(new AssertionError("不应调用不支持该 key 的号段实现"));

        IDGen custom = mock(IDGen.class);
        when(custom.supportsKey()).thenReturn(true);
        when(custom.supports("custom-biz")).thenReturn(true);
        when(custom.get("custom-biz")).thenReturn(new Result("C-99", Status.SUCCESS));
        when(custom.list("custom-biz", 2)).thenReturn(new ResultList(List.of("C-1", "C-2"), Status.SUCCESS));

        IdGenRegistry registry = new IdGenRegistry(List.of(snowflake, segment, custom));

        assertThat(registry.hasKeyBasedGen()).isTrue();
        assertThat(registry.get("order").getId()).isEqualTo("1001");
        assertThat(registry.get("custom-biz").getId()).isEqualTo("C-99");
        assertThat(registry.list("custom-biz", 2).getIdList()).containsExactly("C-1", "C-2");
        verify(snowflake, never()).get(anyString());
        verify(snowflake, never()).list(anyString(), anyInt());
    }

    @Test
    @DisplayName("全部实现均为 keyless 时 hasKeyBasedGen=false 且 get 抛出 IllegalStateException")
    void shouldThrowWhenNoKeyBasedImplAvailable() {
        IDGen snowflake = mock(IDGen.class);
        when(snowflake.supportsKey()).thenReturn(false);
        IdGenRegistry registry = new IdGenRegistry(List.of(snowflake));

        assertThat(registry.hasKeyBasedGen()).isFalse();
        assertThatThrownBy(() -> registry.get("order")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("多个支持策略中前序返回 null 时应继续尝试后续策略，全部返回 null 时抛出 IllegalStateException")
    void shouldFallbackAcrossMatchingStrategiesAndThrowIfAllReturnNull() {
        IDGen first = mock(IDGen.class);
        when(first.supportsKey()).thenReturn(true);
        when(first.supports("biz")).thenReturn(true);
        when(first.get("biz")).thenReturn(null);
        when(first.list("biz", 2)).thenReturn(null);

        IDGen second = mock(IDGen.class);
        when(second.supportsKey()).thenReturn(true);
        when(second.supports("biz")).thenReturn(true);
        when(second.get("biz")).thenReturn(new Result("S-1", Status.SUCCESS));
        when(second.list("biz", 2)).thenReturn(new ResultList(List.of("S-1", "S-2"), Status.SUCCESS));

        IdGenRegistry registry = new IdGenRegistry(List.of(first, second));
        assertThat(registry.get("biz").getId()).isEqualTo("S-1");
        assertThat(registry.list("biz", 2).getIdList()).containsExactly("S-1", "S-2");

        IDGen onlyNull = mock(IDGen.class);
        when(onlyNull.supportsKey()).thenReturn(true);
        when(onlyNull.supports("biz")).thenReturn(true);
        when(onlyNull.get("biz")).thenReturn(null);
        when(onlyNull.list("biz", 2)).thenReturn(null);

        IdGenRegistry nullRegistry = new IdGenRegistry(List.of(onlyNull));
        assertThatThrownBy(() -> nullRegistry.get("biz")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> nullRegistry.list("biz", 2)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("无策略声明支持时应直接抛出 KEY_NOT_EXISTS 而不回退调用首个策略")
    void shouldThrowKeyNotExistsWhenNoneSupportsKey() {
        IDGen primary = mock(IDGen.class);
        when(primary.supportsKey()).thenReturn(true);
        when(primary.supports("missing")).thenReturn(false);

        IdGenRegistry registry = new IdGenRegistry(List.of(primary));
        assertThatThrownBy(() -> registry.get("missing"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.KEY_NOT_EXISTS.getCode());
        assertThatThrownBy(() -> registry.list("missing", 2))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(IdsErrorCodeEnum.KEY_NOT_EXISTS.getCode());

        verify(primary, never()).get(anyString());
        verify(primary, never()).list(anyString(), anyInt());
    }
}
