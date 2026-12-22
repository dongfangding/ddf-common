package com.ddf.boot.common.mvc.config;

import cn.hutool.extra.spring.SpringUtil;
import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.model.common.response.ResponseData;
import com.ddf.boot.common.core.config.CoreAutoConfiguration;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.RequestSignatureVerifier;
import com.ddf.boot.common.mvc.exception200.AbstractExceptionHandler;
import com.ddf.boot.common.mvc.exception200.CommonExceptionAdvice;
import com.ddf.boot.common.mvc.exception200.ExceptionHandlerMapping;
import com.ddf.boot.common.mvc.exception200.GlobalExceptionProcessor;
import com.ddf.boot.common.mvc.i18n.I18nMessageResolver;
import com.ddf.boot.common.mvc.permissionscan.PermissionMenuScanner;
import com.ddf.boot.common.mvc.requestsign.RequestSignAspect;
import java.time.Clock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.cache.CacheAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.when;

/**
 * {@link MvcAutoConfiguration} 单元测试与 {@link WebApplicationContextRunner} 装配测试。
 */
class MvcAutoConfigurationTest {

    private final MvcAutoConfiguration autoConfiguration = new MvcAutoConfiguration();

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    CacheAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class,
                    WebMvcAutoConfiguration.class,
                    CoreAutoConfiguration.class,
                    MvcAutoConfiguration.class));

    @AfterEach
    void tearDown() {
        SpringUtil springUtil = new SpringUtil();
        springUtil.postProcessBeanFactory(null);
        springUtil.setApplicationContext(null);
    }

    @Test
    @DisplayName("应能创建 PermissionMenuScanner 并正确持有 ApplicationContext")
    void shouldCreatePermissionMenuScannerWithApplicationContext() {
        ApplicationContext mockContext = Mockito.mock(ApplicationContext.class);
        PermissionMenuScanner scanner = autoConfiguration.permissionMenuScanner(mockContext);

        assertNotNull(scanner);
        assertInstanceOf(PermissionMenuScanner.class, scanner);
    }

    @Test
    @DisplayName("应能创建独立 RequestSignAspect 并正确注入 GlobalProperties 与 RequestSignatureVerifier")
    void shouldCreateRequestSignAspect() {
        GlobalProperties globalProperties = new GlobalProperties();
        globalProperties.setSignSecret("test-secret");
        @SuppressWarnings("unchecked")
        ObjectProvider<RequestSignatureVerifier> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfUnique()).thenReturn(new RequestSignatureVerifier());

        RequestSignAspect aspect = autoConfiguration.requestSignAspect(globalProperties, provider);

        assertNotNull(aspect);
        assertInstanceOf(RequestSignAspect.class, aspect);
    }

    @Test
    @DisplayName("应能创建 CommonExceptionAdvice 并显式注入 GlobalExceptionProcessor")
    void shouldCreateCommonExceptionAdvice() {
        GlobalExceptionProcessor processor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(new StaticMessageSource()), null, null, null);
        CommonExceptionAdvice advice = autoConfiguration.commonExceptionAdvice(processor);

        assertNotNull(advice);
        assertInstanceOf(CommonExceptionAdvice.class, advice);
        ResponseData<?> response = advice.handlerException(
                new IllegalArgumentException("invalid"),
                new MockHttpServletRequest("GET", "/test"),
                new MockHttpServletResponse());
        assertEquals(BaseErrorCallbackCode.BAD_REQUEST.getCode(), response.getCode());
    }

    @Test
    @DisplayName("WebApplicationContextRunner 组合 CoreAutoConfiguration 与 MvcAutoConfiguration 应完整装配核心 Bean")
    void shouldAutoConfigureCoreAndMvcBeansInWebContext() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PermissionMenuScanner.class);
            assertThat(context).hasSingleBean(RequestSignAspect.class);
            assertThat(context).hasSingleBean(I18nMessageResolver.class);
            assertThat(context).hasSingleBean(GlobalExceptionProcessor.class);
            assertThat(context).hasSingleBean(CommonExceptionAdvice.class);

            CommonExceptionAdvice advice = context.getBean(CommonExceptionAdvice.class);
            ResponseData<?> response = advice.handlerException(
                    new IllegalArgumentException("bad"),
                    new MockHttpServletRequest("GET", "/api/demo"),
                    new MockHttpServletResponse());
            assertThat(response.getCode()).isEqualTo(BaseErrorCallbackCode.BAD_REQUEST.getCode());
        });
    }

    @Test
    @DisplayName("自定义 Bean 存在时，MvcAutoConfiguration 所有 Bean 均应通过 @ConditionalOnMissingBean 退让")
    void shouldBackOffWhenCustomBeansAreRegistered() {
        contextRunner.withUserConfiguration(CustomMvcBeansConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PermissionMenuScanner.class);
            assertThat(context.getBean(PermissionMenuScanner.class))
                    .isSameAs(context.getBean("customPermissionMenuScanner"));
            assertThat(context).hasSingleBean(CommonExceptionAdvice.class);
            assertThat(context.getBean(CommonExceptionAdvice.class))
                    .isSameAs(context.getBean("customCommonExceptionAdvice"));
            assertThat(context).hasSingleBean(GlobalExceptionProcessor.class);
            assertThat(context.getBean(GlobalExceptionProcessor.class))
                    .isSameAs(context.getBean("customGlobalExceptionProcessor"));
            assertThat(context).hasSingleBean(I18nMessageResolver.class);
            assertThat(context.getBean(I18nMessageResolver.class))
                    .isSameAs(context.getBean("customI18nMessageResolver"));
            assertThat(context).hasSingleBean(RequestSignAspect.class);
            assertThat(context.getBean(RequestSignAspect.class))
                    .isSameAs(context.getBean("customRequestSignAspect"));
        });
    }

    @Test
    @DisplayName("存在多个未标注 @Primary 的候选 Bean 时应通过 getIfUnique 降级而非启动失败")
    void shouldDegradeGracefullyWhenMultipleNonPrimaryCandidatesExist() {
        contextRunner.withUserConfiguration(MultipleCandidatesConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RequestSignAspect.class);
            assertThat(context).hasSingleBean(I18nMessageResolver.class);
            assertThat(context).hasSingleBean(GlobalExceptionProcessor.class);
        });
    }

    @Test
    @DisplayName("无参构造的 AbstractExceptionHandler 业务子类应通过 @Autowired setter 自动获得 GlobalExceptionProcessor")
    void shouldInjectProcessorIntoNoArgAbstractExceptionHandlerSubclass() {
        contextRunner.withUserConfiguration(SubclassExceptionHandlerConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            CustomBusinessExceptionHandler handler = context.getBean(CustomBusinessExceptionHandler.class);
            ResponseData<?> response = handler.handlerException(
                    new IllegalArgumentException("from subclass"),
                    new MockHttpServletRequest("GET", "/api/sub"),
                    new MockHttpServletResponse());
            assertThat(response.getCode()).isEqualTo(BaseErrorCallbackCode.BAD_REQUEST.getCode());
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomMvcBeansConfiguration {
        @Bean
        PermissionMenuScanner customPermissionMenuScanner(ApplicationContext applicationContext) {
            return new PermissionMenuScanner(applicationContext);
        }

        @Bean
        I18nMessageResolver customI18nMessageResolver() {
            return new I18nMessageResolver(new StaticMessageSource());
        }

        @Bean
        GlobalExceptionProcessor customGlobalExceptionProcessor(GlobalProperties globalProperties,
                I18nMessageResolver customI18nMessageResolver) {
            return new GlobalExceptionProcessor(globalProperties, customI18nMessageResolver, null, null, null);
        }

        @Bean
        CommonExceptionAdvice customCommonExceptionAdvice(GlobalExceptionProcessor customGlobalExceptionProcessor) {
            return new CommonExceptionAdvice(customGlobalExceptionProcessor);
        }

        @Bean
        RequestSignAspect customRequestSignAspect(GlobalProperties globalProperties) {
            return new RequestSignAspect(globalProperties);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MultipleCandidatesConfiguration {
        @Bean
        ExceptionHandlerMapping mappingOne() {
            return new ExceptionHandlerMapping() {
            };
        }

        @Bean
        ExceptionHandlerMapping mappingTwo() {
            return new ExceptionHandlerMapping() {
            };
        }

        @Bean
        RequestSignatureVerifier verifierOne() {
            return new RequestSignatureVerifier(Clock.systemUTC());
        }

        @Bean
        RequestSignatureVerifier verifierTwo() {
            return new RequestSignatureVerifier(Clock.systemUTC());
        }

        @Bean
        MessageSource extraMessageSource() {
            return new StaticMessageSource();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class SubclassExceptionHandlerConfiguration {
        @Bean
        CustomBusinessExceptionHandler customBusinessExceptionHandler() {
            return new CustomBusinessExceptionHandler();
        }
    }

    static class CustomBusinessExceptionHandler extends AbstractExceptionHandler {
        CustomBusinessExceptionHandler() {
            super();
        }
    }
}
