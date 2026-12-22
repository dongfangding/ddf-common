package com.ddf.boot.common.authentication.config;

import com.ddf.boot.common.authentication.filter.AuthenticateTokenFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AuthenticationWebConfiguration} 测试：验证 {@code autoRegisterFilter} 开关真正生效。
 */
class AuthenticationWebConfigurationTest {

    @Test
    void shouldSkipInterceptorRegistrationWhenAutoRegisterFilterIsFalse() {
        AuthenticationProperties props = new AuthenticationProperties();
        props.setAutoRegisterFilter(false);
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthenticateTokenFilter> provider = mock(ObjectProvider.class);
        InterceptorRegistry registry = mock(InterceptorRegistry.class);

        new AuthenticationWebConfiguration(provider, props).addInterceptors(registry);

        verify(registry, never()).addInterceptor(any());
    }

    @Test
    void shouldRegisterInterceptorWhenAutoRegisterFilterIsTrue() {
        AuthenticationProperties props = new AuthenticationProperties();
        props.setAutoRegisterFilter(true);
        AuthenticateTokenFilter filter = mock(AuthenticateTokenFilter.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthenticateTokenFilter> provider = mock(ObjectProvider.class);
        org.mockito.Mockito.doAnswer(inv -> {
            java.util.function.Consumer<AuthenticateTokenFilter> consumer = inv.getArgument(0);
            consumer.accept(filter);
            return null;
        }).when(provider).ifAvailable(any());

        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(filter)).thenReturn(registration);

        new AuthenticationWebConfiguration(provider, props).addInterceptors(registry);

        verify(registry).addInterceptor(filter);
        verify(registration).addPathPatterns("/**");
    }
}
