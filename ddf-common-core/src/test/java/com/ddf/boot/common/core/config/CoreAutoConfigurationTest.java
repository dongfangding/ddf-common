package com.ddf.boot.common.core.config;

import cn.hutool.extra.spring.SpringUtil;
import com.ddf.boot.common.core.authentication.DefaultTokenGenerator;
import com.ddf.boot.common.core.authentication.TokenGenerator;
import com.ddf.boot.common.core.crypto.GlobalCrypto;
import com.ddf.boot.common.core.crypto.RequestSignatureVerifier;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.context.scope.refresh.RefreshScope;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link CoreAutoConfiguration} 自动装配与 {@code @ConditionalOnMissingBean} 退让测试。
 */
class CoreAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory().registerScope("refresh", new RefreshScope()))
            .withConfiguration(AutoConfigurations.of(CoreAutoConfiguration.class));

    @AfterEach
    void resetSpringContext() {
        new SpringUtil().setApplicationContext(null);
    }

    @Test
    @DisplayName("默认应自动装配 GlobalCrypto、RequestSignatureVerifier、LocalIdGenerator 与 TokenGenerator")
    void shouldAutoConfigureCoreBeansByDefault() {
        contextRunner
                .withPropertyValues("customizer.infra.global-properties.aes-secret=0123456789abcdef0123456789abcdef")
                .run(context -> {
                    assertThat(context).hasSingleBean(GlobalCrypto.class);
                    assertThat(context).hasSingleBean(RequestSignatureVerifier.class);
                    assertThat(context).hasSingleBean(LocalIdGenerator.class);
                    assertThat(context).hasSingleBean(TokenGenerator.class);
                    assertThat(context).hasSingleBean(DefaultTokenGenerator.class);

                    GlobalCrypto crypto = context.getBean(GlobalCrypto.class);
                    String cipher = crypto.aesEncryptHex("hello-core");
                    assertThat(crypto.aesDecryptStr(cipher)).isEqualTo("hello-core");
                });
    }

    @Test
    @DisplayName("用户自定义 GlobalCrypto Bean 时应退让")
    void shouldBackOffWhenCustomGlobalCryptoProvided() {
        GlobalCrypto custom = new GlobalCrypto(new GlobalProperties());
        contextRunner
                .withBean(GlobalCrypto.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(GlobalCrypto.class);
                    assertThat(context.getBean(GlobalCrypto.class)).isSameAs(custom);
                });
    }

    @Test
    @DisplayName("用户自定义 RequestSignatureVerifier Bean 时应退让")
    void shouldBackOffWhenCustomRequestSignatureVerifierProvided() {
        RequestSignatureVerifier custom = new RequestSignatureVerifier(
                Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC));
        contextRunner
                .withBean(RequestSignatureVerifier.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(RequestSignatureVerifier.class);
                    assertThat(context.getBean(RequestSignatureVerifier.class)).isSameAs(custom);
                });
    }

    @Test
    @DisplayName("用户自定义 LocalIdGenerator Bean 时应退让")
    void shouldBackOffWhenCustomLocalIdGeneratorProvided() {
        LocalIdGenerator custom = new LocalIdGenerator(7L, 3L);
        contextRunner
                .withBean(LocalIdGenerator.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(LocalIdGenerator.class);
                    assertThat(context.getBean(LocalIdGenerator.class)).isSameAs(custom);
                });
    }

    @Test
    @DisplayName("用户自定义 TokenGenerator Bean 时应退让")
    void shouldBackOffWhenCustomTokenGeneratorProvided() {
        TokenGenerator custom = Mockito.mock(TokenGenerator.class);
        contextRunner
                .withBean(TokenGenerator.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(TokenGenerator.class);
                    assertThat(context).doesNotHaveBean(DefaultTokenGenerator.class);
                    assertThat(context.getBean(TokenGenerator.class)).isSameAs(custom);
                });
    }
}
