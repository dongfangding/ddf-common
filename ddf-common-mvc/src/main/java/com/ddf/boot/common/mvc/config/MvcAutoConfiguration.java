package com.ddf.boot.common.mvc.config;

import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.RequestSignatureVerifier;
import com.ddf.boot.common.core.helper.EnvironmentHelper;
import com.ddf.boot.common.mvc.exception200.CommonExceptionAdvice;
import com.ddf.boot.common.mvc.exception200.ExceptionHandlerMapping;
import com.ddf.boot.common.mvc.exception200.GlobalExceptionProcessor;
import com.ddf.boot.common.mvc.i18n.I18nMessageResolver;
import com.ddf.boot.common.mvc.permissionscan.PermissionMenuScanner;
import com.ddf.boot.common.mvc.requestsign.RequestSignAspect;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * MVC 核心模块的自动装配。
 *
 * @author dongfang.ding
 * @since 2020/8/15 0015 17:59
 */
@Slf4j
@AutoConfiguration
@Import(CoreWebConfig.class)
public class MvcAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public PermissionMenuScanner permissionMenuScanner(ApplicationContext applicationContext) {
        return new PermissionMenuScanner(applicationContext);
    }

    @Bean
    @ConditionalOnMissingBean
    public RequestSignAspect requestSignAspect(GlobalProperties globalProperties,
            ObjectProvider<RequestSignatureVerifier> signatureVerifierProvider) {
        return new RequestSignAspect(globalProperties,
                resolveUniqueBean(signatureVerifierProvider, "RequestSignatureVerifier",
                        RequestSignatureVerifier::new));
    }

    @Bean
    @ConditionalOnMissingBean
    public I18nMessageResolver i18nMessageResolver(ObjectProvider<MessageSource> messageSourceProvider) {
        return new I18nMessageResolver(resolveUniqueBean(messageSourceProvider, "MessageSource", () -> null));
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionProcessor globalExceptionProcessor(GlobalProperties globalProperties,
            I18nMessageResolver i18nMessageResolver,
            ObjectProvider<ExceptionHandlerMapping> exceptionHandlerMappingProvider,
            ObjectProvider<EnvironmentHelper> environmentHelperProvider,
            ApplicationEventPublisher applicationEventPublisher) {
        return new GlobalExceptionProcessor(globalProperties, i18nMessageResolver,
                resolveUniqueBean(exceptionHandlerMappingProvider, "ExceptionHandlerMapping", () -> null),
                environmentHelperProvider.getIfAvailable(),
                applicationEventPublisher);
    }

    @Bean
    @ConditionalOnMissingBean
    public CommonExceptionAdvice commonExceptionAdvice(GlobalExceptionProcessor globalExceptionProcessor) {
        return new CommonExceptionAdvice(globalExceptionProcessor);
    }

    private <T> T resolveUniqueBean(ObjectProvider<T> provider, String beanType, Supplier<T> fallbackSupplier) {
        T unique = provider.getIfUnique();
        if (unique != null) {
            return unique;
        }
        Stream<T> candidates = provider.stream();
        if (candidates != null && candidates.findAny().isPresent()) {
            log.warn("检测到多个 {} 候选 Bean 且未标记 @Primary，将回退使用默认策略，建议为唯一生效的 Bean 标注 @Primary",
                    beanType);
        }
        return fallbackSupplier.get();
    }
}
