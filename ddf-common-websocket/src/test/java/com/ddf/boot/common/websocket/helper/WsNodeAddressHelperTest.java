package com.ddf.boot.common.websocket.helper;

import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.core.helper.EnvironmentHelper;
import com.ddf.boot.common.websocket.listeners.RemoveOfflineKeyListener;
import java.lang.reflect.Method;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link WsNodeAddressHelper} 与 {@link RemoveOfflineKeyListener} 统一端口解析与启动清理防护测试。
 */
class WsNodeAddressHelperTest {

    @Test
    void shouldPreferLocalServerPortThenServerPortAndFallbackToDefault8080() {
        MockEnvironment both = new MockEnvironment()
                .withProperty("local.server.port", "18080")
                .withProperty("server.port", "9090");
        assertThat(WsNodeAddressHelper.resolvePort(both)).isEqualTo(18080);
        assertThat(WsNodeAddressHelper.resolveLocalAddress(both)).isEqualTo(NetUtils.getLocalAddress(18080));

        MockEnvironment invalidLocal = new MockEnvironment()
                .withProperty("local.server.port", "not-a-port")
                .withProperty("server.port", "9090");
        assertThat(WsNodeAddressHelper.resolvePort(invalidLocal)).isEqualTo(9090);

        MockEnvironment outOfRange = new MockEnvironment()
                .withProperty("local.server.port", "0")
                .withProperty("server.port", "70000");
        assertThat(WsNodeAddressHelper.resolvePort(outOfRange)).isEqualTo(WsNodeAddressHelper.DEFAULT_PORT);

        MockEnvironment empty = new MockEnvironment();
        assertThat(WsNodeAddressHelper.resolvePort(empty)).isEqualTo(WsNodeAddressHelper.DEFAULT_PORT);
        assertThat(WsNodeAddressHelper.resolvePort((org.springframework.core.env.Environment) null))
                .isEqualTo(WsNodeAddressHelper.DEFAULT_PORT);
    }

    @Test
    void shouldResolvePortFromEnvironmentHelperWithoutReflectionAndFallbackSafely() {
        assertThat(Arrays.stream(WsNodeAddressHelper.class.getDeclaredMethods()).map(Method::getName))
                .doesNotContain("extractEnvironment");

        EnvironmentHelper emptyHelper = new EnvironmentHelper(new MockEnvironment());
        assertThat(WsNodeAddressHelper.resolvePort(emptyHelper)).isEqualTo(8080);

        EnvironmentHelper validServerPortHelper = new EnvironmentHelper(
                new MockEnvironment().withProperty("server.port", "19091"));
        assertThat(WsNodeAddressHelper.resolvePort(validServerPortHelper)).isEqualTo(19091);

        EnvironmentHelper mockedOk = mock(EnvironmentHelper.class);
        when(mockedOk.getPort()).thenReturn(9091);
        assertThat(WsNodeAddressHelper.resolvePort(mockedOk)).isEqualTo(9091);

        EnvironmentHelper mockedNpe = mock(EnvironmentHelper.class);
        when(mockedNpe.getPort()).thenThrow(new NullPointerException("server.port missing"));
        assertThat(WsNodeAddressHelper.resolvePort(mockedNpe)).isEqualTo(8080);
    }

    @Test
    void shouldClearNodeSessionsUsingUnifiedPortResolutionAndGuardContextRefreshedEvents() {
        WsSessionRegistry registry = mock(WsSessionRegistry.class);

        // server.port 缺失时不再因 port 为 null 静默跳过清理，而是回退 8080
        RemoveOfflineKeyListener defaultPortListener = new RemoveOfflineKeyListener(registry, new MockEnvironment());
        defaultPortListener.clearOnline();
        verify(registry).clearNodeSessions(eq(NetUtils.getLocalHostAddress()), eq("8080"), anyLong());

        // 存在 local.server.port 时优先使用 local.server.port，且仅响应自身 ApplicationContext 的首次 ContextRefreshedEvent
        WsSessionRegistry registry2 = mock(WsSessionRegistry.class);
        MockEnvironment localPortEnv = new MockEnvironment()
                .withProperty("local.server.port", "18088")
                .withProperty("server.port", "0");
        RemoveOfflineKeyListener localPortListener = new RemoveOfflineKeyListener(registry2, localPortEnv);
        ApplicationContext ownContext = mock(ApplicationContext.class);
        ApplicationContext childContext = mock(ApplicationContext.class);
        localPortListener.setApplicationContext(ownContext);

        // 子容器刷新事件应忽略
        localPortListener.onApplicationEvent(new ContextRefreshedEvent(childContext));
        verify(registry2, never()).clearNodeSessions(eq(NetUtils.getLocalHostAddress()), eq("18088"), anyLong());

        // 自身容器首次刷新应触发一次清理（携带 startupMillis）
        localPortListener.onApplicationEvent(new ContextRefreshedEvent(ownContext));
        // 再次刷新不应重复触发
        localPortListener.onApplicationEvent(new ContextRefreshedEvent(ownContext));
        verify(registry2, times(1)).clearNodeSessions(eq(NetUtils.getLocalHostAddress()), eq("18088"), anyLong());
    }
}
