package com.ddf.common.captcha.config;

import com.anji.captcha.model.common.CaptchaTypeEnum;
import com.anji.captcha.service.CaptchaService;
import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import com.ddf.common.captcha.constants.CaptchaConst;
import com.ddf.common.captcha.handler.AjCaptchaHandler;
import com.ddf.common.captcha.handler.CaptchaHandler;
import com.ddf.common.captcha.handler.MathCaptchaHandler;
import com.ddf.common.captcha.handler.TextCaptchaHandler;
import com.ddf.common.captcha.helper.CaptchaHelper;
import com.ddf.common.captcha.producer.MathKaptchaTextCreator;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.properties.KaptchaProperties;
import com.ddf.common.captcha.storage.CaptchaStorage;
import com.ddf.common.captcha.storage.LocalCaptchaStorage;
import com.ddf.common.captcha.storage.RedisCaptchaStorage;
import com.google.code.kaptcha.Constants;
import com.google.code.kaptcha.impl.DefaultKaptcha;
import com.google.code.kaptcha.impl.NoNoise;
import com.google.code.kaptcha.util.Config;
import java.util.List;
import java.util.Properties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;

import static com.google.code.kaptcha.Constants.KAPTCHA_TEXTPRODUCER_IMPL;

/**
 * 验证码自动配置：显式注册统一存储 seam、4 种对称 {@link CaptchaHandler} 适配器与瘦门面 {@link CaptchaHelper}。
 *
 * @author Snowball
 * @version 1.0
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "com.ddf.boot.common.redis.config.RedisCustomizeAutoConfiguration"
})
@EnableConfigurationProperties(CaptchaProperties.class)
public class CaptchaAutoConfiguration {

    private final CaptchaProperties properties;

    public CaptchaAutoConfiguration(CaptchaProperties properties) {
        this.properties = properties;
    }

    @Bean(name = CaptchaConst.KAPTCHA_DEFAULT)
    public DefaultKaptcha defaultKaptcha() {
        DefaultKaptcha defaultKaptcha = new DefaultKaptcha();
        defaultKaptcha.setConfig(new Config(buildProperties()));
        return defaultKaptcha;
    }

    @Bean(name = CaptchaConst.KAPTCHA_MATH)
    public DefaultKaptcha mathKaptcha() {
        Properties prop = buildProperties();
        prop.setProperty(KAPTCHA_TEXTPRODUCER_IMPL, MathKaptchaTextCreator.class.getName());
        prop.setProperty(Constants.KAPTCHA_NOISE_IMPL, NoNoise.class.getName());
        DefaultKaptcha defaultKaptcha = new DefaultKaptcha();
        defaultKaptcha.setConfig(new Config(prop));
        return defaultKaptcha;
    }

    @Bean
    @ConditionalOnMissingBean(CaptchaStorage.class)
    @ConditionalOnBean({StringRedisTemplate.class, RedisTemplateHelper.class})
    @ConditionalOnProperty(prefix = "customizer.infra.captcha", name = "cache-type", havingValue = "redis", matchIfMissing = true)
    public CaptchaStorage captchaStorage(StringRedisTemplate stringRedisTemplate,
            RedisTemplateHelper redisTemplateHelper) {
        return new RedisCaptchaStorage(stringRedisTemplate, redisTemplateHelper);
    }

    @Bean
    @ConditionalOnMissingBean(CaptchaStorage.class)
    @ConditionalOnProperty(prefix = "customizer.infra.captcha", name = "cache-type", havingValue = "local")
    public CaptchaStorage localCaptchaStorage() {
        return new LocalCaptchaStorage();
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    public CaptchaHandler textCaptchaHandler(@Qualifier(CaptchaConst.KAPTCHA_DEFAULT) DefaultKaptcha defaultKaptcha,
            CaptchaStorage captchaStorage, ObjectProvider<LocalIdGenerator> localIdGeneratorProvider) {
        return new TextCaptchaHandler(defaultKaptcha, properties, captchaStorage,
                localIdGeneratorProvider.getIfAvailable(LocalIdGenerator::defaultInstance));
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    public CaptchaHandler mathCaptchaHandler(@Qualifier(CaptchaConst.KAPTCHA_MATH) DefaultKaptcha mathKaptcha,
            CaptchaStorage captchaStorage, ObjectProvider<LocalIdGenerator> localIdGeneratorProvider) {
        return new MathCaptchaHandler(mathKaptcha, properties, captchaStorage,
                localIdGeneratorProvider.getIfAvailable(LocalIdGenerator::defaultInstance));
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    public CaptchaHandler clickWordsCaptchaHandler(List<CaptchaService> captchaServices) {
        return new AjCaptchaHandler(CaptchaType.CLICK_WORDS, CaptchaTypeEnum.CLICKWORD,
                resolveCaptchaService(captchaServices, CaptchaTypeEnum.CLICKWORD));
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    public CaptchaHandler picSlideCaptchaHandler(List<CaptchaService> captchaServices) {
        return new AjCaptchaHandler(CaptchaType.PIC_SLIDE, CaptchaTypeEnum.BLOCKPUZZLE,
                resolveCaptchaService(captchaServices, CaptchaTypeEnum.BLOCKPUZZLE));
    }

    static CaptchaService resolveCaptchaService(List<CaptchaService> captchaServices, CaptchaTypeEnum targetType) {
        if (captchaServices == null || captchaServices.isEmpty()) {
            throw new IllegalStateException("未找到可用的 CaptchaService 实现，目标类型: " + targetType.getCodeValue());
        }
        String expectedType = targetType.getCodeValue();
        CaptchaService defaultService = null;
        for (CaptchaService service : captchaServices) {
            if (service == null) {
                continue;
            }
            String actualType = service.captchaType();
            if (expectedType.equals(actualType)) {
                return service;
            }
            if (CaptchaTypeEnum.DEFAULT.getCodeValue().equals(actualType) && defaultService == null) {
                defaultService = service;
            }
        }
        if (defaultService != null) {
            return defaultService;
        }
        throw new IllegalStateException("未找到匹配的 CaptchaService 实现，目标类型: " + expectedType);
    }

    @Bean
    @ConditionalOnMissingBean
    public CaptchaHelper captchaHelper(List<CaptchaHandler> handlers, CaptchaStorage captchaStorage,
            ObjectProvider<LocalIdGenerator> localIdGeneratorProvider,
            ApplicationEventPublisher applicationEventPublisher) {
        return new CaptchaHelper(handlers, captchaStorage, properties,
                localIdGeneratorProvider.getIfAvailable(LocalIdGenerator::defaultInstance),
                applicationEventPublisher);
    }

    private Properties buildProperties() {
        Properties prop = new Properties();
        KaptchaProperties kaptchaProperties = properties.getKaptcha();

        prop.setProperty(Constants.KAPTCHA_IMAGE_WIDTH, String.valueOf(kaptchaProperties.getWidth()));
        prop.setProperty(Constants.KAPTCHA_IMAGE_HEIGHT, String.valueOf(kaptchaProperties.getHeight()));
        prop.setProperty(Constants.KAPTCHA_OBSCURIFICATOR_IMPL, kaptchaProperties.getObscurificator());

        KaptchaProperties.Content content = kaptchaProperties.getContent();
        prop.setProperty(Constants.KAPTCHA_TEXTPRODUCER_CHAR_STRING, content.getSource());
        prop.setProperty(Constants.KAPTCHA_TEXTPRODUCER_CHAR_LENGTH, String.valueOf(content.getLength()));
        prop.setProperty(Constants.KAPTCHA_TEXTPRODUCER_CHAR_SPACE, String.valueOf(content.getSpace()));

        KaptchaProperties.BackgroundColor backgroundColor = kaptchaProperties.getBackgroundColor();
        prop.setProperty(Constants.KAPTCHA_BACKGROUND_CLR_FROM, backgroundColor.getFrom());
        prop.setProperty(Constants.KAPTCHA_BACKGROUND_CLR_TO, backgroundColor.getTo());

        KaptchaProperties.Border border = kaptchaProperties.getBorder();
        prop.setProperty(Constants.KAPTCHA_BORDER, border.getEnabled() ? "yes" : "no");
        prop.setProperty(Constants.KAPTCHA_BORDER_COLOR, border.getColor());
        prop.setProperty(Constants.KAPTCHA_BORDER_THICKNESS, String.valueOf(border.getThickness()));

        KaptchaProperties.Font font = kaptchaProperties.getFont();
        prop.setProperty(Constants.KAPTCHA_TEXTPRODUCER_FONT_NAMES, font.getName());
        prop.setProperty(Constants.KAPTCHA_TEXTPRODUCER_FONT_SIZE, String.valueOf(font.getSize()));
        prop.setProperty(Constants.KAPTCHA_TEXTPRODUCER_FONT_COLOR, font.getColor());

        return prop;
    }
}
