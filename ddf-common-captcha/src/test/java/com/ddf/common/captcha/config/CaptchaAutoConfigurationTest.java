package com.ddf.common.captcha.config;

import com.anji.captcha.model.common.CaptchaTypeEnum;
import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaCacheService;
import com.anji.captcha.service.CaptchaService;
import com.anji.captcha.service.impl.CaptchaServiceFactory;
import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.api.model.captcha.request.CaptchaCheckRequest;
import com.ddf.boot.common.api.model.captcha.request.CaptchaRequest;
import com.ddf.boot.common.api.model.captcha.response.CaptchaResult;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import com.ddf.common.captcha.handler.CaptchaHandler;
import com.ddf.common.captcha.helper.CaptchaHelper;
import com.ddf.common.captcha.producer.AnJiCaptchaCacheService;
import com.ddf.common.captcha.properties.AjCaptchaProperties;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.storage.CaptchaStorage;
import com.ddf.common.captcha.storage.LocalCaptchaStorage;
import com.ddf.common.captcha.storage.RedisCaptchaStorage;
import jakarta.annotation.PostConstruct;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link CaptchaAutoConfiguration}、{@link AjCaptchaAutoConfiguration} 与 {@link AjCaptchaStorageAutoConfiguration} 装配测试。
 */
class CaptchaAutoConfigurationTest {

    @Test
    void shouldInjectDistinctCaptchaServiceForClickWordsAndPicSlide() {
        CaptchaService clickWordService = mock(CaptchaService.class);
        when(clickWordService.captchaType()).thenReturn(CaptchaTypeEnum.CLICKWORD.getCodeValue());
        ResponseModel clickResp = okResponse("click-token");
        when(clickWordService.get(any())).thenReturn(clickResp);

        CaptchaService blockPuzzleService = mock(CaptchaService.class);
        when(blockPuzzleService.captchaType()).thenReturn(CaptchaTypeEnum.BLOCKPUZZLE.getCodeValue());
        ResponseModel slideResp = okResponse("slide-token");
        when(blockPuzzleService.get(any())).thenReturn(slideResp);

        CaptchaAutoConfiguration config = new CaptchaAutoConfiguration(new CaptchaProperties());
        List<CaptchaService> services = List.of(clickWordService, blockPuzzleService);

        CaptchaHandler clickHandler = config.clickWordsCaptchaHandler(services);
        CaptchaHandler slideHandler = config.picSlideCaptchaHandler(services);

        assertThat(clickHandler.generate().getUuid()).isEqualTo("click-token");
        assertThat(slideHandler.generate().getUuid()).isEqualTo("slide-token");
        verify(clickWordService).get(any());
        verify(blockPuzzleService).get(any());
    }

    @Test
    void shouldFallbackOnlyWhenDefaultCaptchaServiceExists() {
        CaptchaService clickWordService = mock(CaptchaService.class);
        when(clickWordService.captchaType()).thenReturn(CaptchaTypeEnum.CLICKWORD.getCodeValue());

        CaptchaService defaultService = mock(CaptchaService.class);
        when(defaultService.captchaType()).thenReturn(CaptchaTypeEnum.DEFAULT.getCodeValue());

        // 存在 default 实现时回退到 default
        assertThat(CaptchaAutoConfiguration.resolveCaptchaService(
                List.of(clickWordService, defaultService), CaptchaTypeEnum.BLOCKPUZZLE))
                .isSameAs(defaultService);

        // 仅有 clickWord 且无 default 时不得误绑到 clickWord
        assertThatThrownBy(() -> CaptchaAutoConfiguration.resolveCaptchaService(
                List.of(clickWordService), CaptchaTypeEnum.BLOCKPUZZLE))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void ajCaptchaAutoConfigurationShouldRunAfterRedisAutoConfigurationAndInitializeCacheBeforeService() {
        AutoConfiguration autoConfig = AjCaptchaAutoConfiguration.class.getAnnotation(AutoConfiguration.class);
        assertThat(autoConfig).isNotNull();
        assertThat(autoConfig.afterName()).contains("org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration");
        assertThat(AjCaptchaStorageAutoConfiguration.class.getAnnotation(AutoConfigureBefore.class)).isNull();

        CaptchaCacheService originalRedis = CaptchaServiceFactory.cacheService.get("redis");
        try {
            // 刻意清空 redis SPI 缓存，验证真实自动配置排序下先注册 AjCaptchaCacheService 再初始化 CaptchaService
            CaptchaServiceFactory.cacheService.remove("redis");
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(AjCaptchaAutoConfiguration.class, RedisAutoConfiguration.class))
                    .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                    .withPropertyValues("aj.captcha.cache-type=redis")
                    .run(ctx -> {
                        assertThat(ctx).hasNotFailed();
                        assertThat(ctx).hasSingleBean(StringRedisTemplate.class);
                        assertThat(ctx).hasBean("AjCaptchaCacheService");
                        assertThat(ctx).hasSingleBean(CaptchaCacheService.class);
                        CaptchaCacheService registered = ctx.getBean("AjCaptchaCacheService", CaptchaCacheService.class);
                        assertThat(CaptchaServiceFactory.cacheService.get("redis")).isSameAs(registered);
                        assertThat(ctx.getBeansOfType(CaptchaService.class)).hasSize(2);
                    });
        } finally {
            if (originalRedis == null) {
                CaptchaServiceFactory.cacheService.remove("redis");
            } else {
                CaptchaServiceFactory.cacheService.put("redis", originalRedis);
            }
        }
    }

    @Test
    void storageAutoConfigurationShouldRegisterUnderRedisKeyAndRespectLocalProperty() {
        CaptchaCacheService originalLocal = CaptchaServiceFactory.cacheService.get("local");
        CaptchaCacheService originalRedis = CaptchaServiceFactory.cacheService.get("redis");
        try {
            ApplicationContextRunner runner = new ApplicationContextRunner()
                    .withUserConfiguration(AjCaptchaStorageAutoConfiguration.class)
                    .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class));

            runner.run(ctx -> {
                assertThat(ctx).hasSingleBean(CaptchaCacheService.class);
                CaptchaCacheService registered = ctx.getBean(CaptchaCacheService.class);
                assertThat(CaptchaServiceFactory.cacheService.get("redis")).isSameAs(registered);
                assertThat(CaptchaServiceFactory.cacheService.get("local")).isSameAs(originalLocal);
            });

            runner.withPropertyValues("aj.captcha.cache-type=local")
                    .run(ctx -> assertThat(ctx).doesNotHaveBean(CaptchaCacheService.class));

            runner.withPropertyValues("customizer.infra.captcha.cache-type=local")
                    .run(ctx -> assertThat(ctx).doesNotHaveBean(CaptchaCacheService.class));
        } finally {
            if (originalRedis == null) {
                CaptchaServiceFactory.cacheService.remove("redis");
            } else {
                CaptchaServiceFactory.cacheService.put("redis", originalRedis);
            }
            if (originalLocal == null) {
                CaptchaServiceFactory.cacheService.remove("local");
            } else {
                CaptchaServiceFactory.cacheService.put("local", originalLocal);
            }
        }
    }

    @Test
    void builtinHandlersShouldDeclareLowestPrecedenceAndPreferUnorderedCustomHandler() throws Exception {
        for (String methodName : List.of("textCaptchaHandler", "mathCaptchaHandler",
                "clickWordsCaptchaHandler", "picSlideCaptchaHandler")) {
            Method matched = null;
            for (Method method : CaptchaAutoConfiguration.class.getDeclaredMethods()) {
                if (method.getName().equals(methodName)) {
                    matched = method;
                    break;
                }
            }
            assertThat(matched).as("方法 %s 应存在", methodName).isNotNull();
            Order order = matched.getAnnotation(Order.class);
            assertThat(order).as("方法 %s 应声明 @Order", methodName).isNotNull();
            assertThat(order.value()).isEqualTo(Ordered.LOWEST_PRECEDENCE);
        }

        // local 模式下无需任何 Redis Bean 即可启动，且未标注 @Order 的自定义 CaptchaHandler 优先于内置实现
        new ApplicationContextRunner()
                .withUserConfiguration(CustomTextHandlerConfig.class)
                .withConfiguration(AutoConfigurations.of(AjCaptchaAutoConfiguration.class, CaptchaAutoConfiguration.class))
                .withPropertyValues("customizer.infra.captcha.cache-type=local")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).hasSingleBean(CaptchaStorage.class);
                    assertThat(ctx.getBean(CaptchaStorage.class)).isInstanceOf(LocalCaptchaStorage.class);
                    assertThat(ctx).doesNotHaveBean(StringRedisTemplate.class);
                    CaptchaHelper helper = ctx.getBean(CaptchaHelper.class);
                    CaptchaResult result = helper.generate(CaptchaRequest.builder().captchaType(CaptchaType.TEXT).build());
                    assertThat(result.getUuid()).isEqualTo("custom-text-uuid");
                });
    }

    @Test
    void captchaAutoConfigurationShouldRunAfterRedisAutoConfigurationInDefaultRedisMode() {
        AutoConfiguration autoConfig = CaptchaAutoConfiguration.class.getAnnotation(AutoConfiguration.class);
        assertThat(autoConfig).isNotNull();
        assertThat(autoConfig.afterName()).contains(
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "com.ddf.boot.common.redis.config.RedisCustomizeAutoConfiguration"
        );

        CaptchaCacheService originalRedis = CaptchaServiceFactory.cacheService.get("redis");
        try {
            CaptchaServiceFactory.cacheService.remove("redis");
            // 刻意把 CaptchaAutoConfiguration 放在 RedisAutoConfiguration 之前，验证 @AutoConfiguration(afterName=...) 真实生效
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(
                            CaptchaAutoConfiguration.class,
                            RedisAutoConfiguration.class,
                            AjCaptchaAutoConfiguration.class))
                    .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                    .withBean(RedisTemplateHelper.class, () -> mock(RedisTemplateHelper.class))
                    .run(ctx -> {
                        assertThat(ctx).hasNotFailed();
                        assertThat(ctx).hasSingleBean(StringRedisTemplate.class);
                        assertThat(ctx).hasSingleBean(CaptchaStorage.class);
                        assertThat(ctx.getBean(CaptchaStorage.class)).isInstanceOf(RedisCaptchaStorage.class);
                        assertThat(ctx).hasSingleBean(CaptchaHelper.class);
                    });
        } finally {
            if (originalRedis == null) {
                CaptchaServiceFactory.cacheService.remove("redis");
            } else {
                CaptchaServiceFactory.cacheService.put("redis", originalRedis);
            }
        }
    }

    @Test
    void captchaPropertiesShouldMergeCleanlyWithoutPostConstructRaceAndSupportCustomOtherCaptchaService() {
        assertThat(CaptchaProperties.class.getAnnotation(AutoConfigureBefore.class)).isNull();
        for (Method method : CaptchaProperties.class.getDeclaredMethods()) {
            assertThat(method.getAnnotation(PostConstruct.class)).isNull();
        }

        // 验证 resolveProperties 显式合并 CaptchaProperties 覆盖项
        AjCaptchaProperties base = new AjCaptchaProperties();
        CaptchaProperties captchaProperties = new CaptchaProperties();
        captchaProperties.setCacheType(AjCaptchaProperties.StorageType.local);
        captchaProperties.getAj().setType(CaptchaTypeEnum.BLOCKPUZZLE);
        captchaProperties.getAj().setWaterMark("TestMark");
        captchaProperties.getAj().setAesStatus(true);

        AjCaptchaProperties merged = AjCaptchaServiceAutoConfiguration.resolveProperties(base, captchaProperties);
        Properties built = new AjCaptchaServiceAutoConfiguration().buildProperties(merged);
        assertThat(built.getProperty("captcha.cacheType")).isEqualTo("local");
        assertThat(built.getProperty("captcha.type")).isEqualTo(CaptchaTypeEnum.BLOCKPUZZLE.getCodeValue());
        assertThat(built.getProperty("captcha.water.mark")).isEqualTo("TestMark");
        assertThat(built.getProperty("captcha.aes.status")).isEqualTo("true");

        // 完整上下文验证：即使 AjCaptchaAutoConfiguration 在前，customizer.infra.captcha.aj.type 仍正确生效
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AjCaptchaAutoConfiguration.class, CaptchaAutoConfiguration.class))
                .withPropertyValues(
                        "customizer.infra.captcha.cache-type=local",
                        "customizer.infra.captcha.aj.type=BLOCKPUZZLE"
                )
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    CaptchaService primary = ctx.getBean("captchaService", CaptchaService.class);
                    CaptchaService other = ctx.getBean("otherCaptchaService", CaptchaService.class);
                    assertThat(primary.captchaType()).isEqualTo(CaptchaTypeEnum.BLOCKPUZZLE.getCodeValue());
                    assertThat(other.captchaType()).isEqualTo(CaptchaTypeEnum.CLICKWORD.getCodeValue());
                });

        // 验证 @ConditionalOnMissingBean(name = "otherCaptchaService") 允许自定义覆盖而不触发 Bean 定义冲突
        CaptchaService customOther = mock(CaptchaService.class);
        when(customOther.captchaType()).thenReturn(CaptchaTypeEnum.DEFAULT.getCodeValue());
        new ApplicationContextRunner()
                .withBean("otherCaptchaService", CaptchaService.class, () -> customOther)
                .withConfiguration(AutoConfigurations.of(AjCaptchaAutoConfiguration.class, CaptchaAutoConfiguration.class))
                .withPropertyValues("customizer.infra.captcha.cache-type=local")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean("otherCaptchaService", CaptchaService.class)).isSameAs(customOther);
                });
    }

    @Test
    void captchaPropertiesAndAnJiCacheServiceShouldGuardInvalidValues() {
        CaptchaProperties props = new CaptchaProperties();
        assertThat(props.getKeyExpiredSeconds()).isEqualTo(CaptchaProperties.DEFAULT_KEY_EXPIRED_SECONDS);
        props.setKeyExpiredSeconds(null);
        assertThat(props.getKeyExpiredSeconds()).isEqualTo(CaptchaProperties.DEFAULT_KEY_EXPIRED_SECONDS);
        props.setKeyExpiredSeconds(60);
        assertThat(props.getKeyExpiredSeconds()).isEqualTo(60);
        assertThatThrownBy(() -> props.setKeyExpiredSeconds(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> props.setKeyExpiredSeconds(-10)).isInstanceOf(IllegalArgumentException.class);

        AnJiCaptchaCacheService uninitializedCache = new AnJiCaptchaCacheService();
        assertThatThrownBy(() -> uninitializedCache.set("k", "v", 10)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> uninitializedCache.exists("k")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> uninitializedCache.delete("k")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> uninitializedCache.get("k")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> uninitializedCache.increment("k", 1L)).isInstanceOf(IllegalStateException.class);
    }

    private static ResponseModel okResponse(String token) {
        CaptchaVO vo = new CaptchaVO();
        vo.setToken(token);
        ResponseModel model = new ResponseModel();
        model.setRepCode("0000");
        model.setRepData(vo);
        return model;
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomTextHandlerConfig {

        @Bean
        CaptchaHandler customTextCaptchaHandler() {
            return new CaptchaHandler() {
                @Override
                public CaptchaType getCaptchaType() {
                    return CaptchaType.TEXT;
                }

                @Override
                public CaptchaResult generate() {
                    CaptchaResult result = new CaptchaResult();
                    result.setUuid("custom-text-uuid");
                    return result;
                }

                @Override
                public void verify(CaptchaCheckRequest request) {
                }
            };
        }
    }
}
