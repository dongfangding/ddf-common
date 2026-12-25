package com.ddf.common.captcha.config;

import com.anji.captcha.service.CaptchaCacheService;
import com.anji.captcha.service.impl.CaptchaServiceFactory;
import com.ddf.common.captcha.producer.AnJiCaptchaCacheService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * AnJi 验证码缓存 SPI 桥接配置。
 */
@Configuration
@ConditionalOnProperty(prefix = "aj.captcha", name = "cache-type", havingValue = "redis", matchIfMissing = true)
public class AjCaptchaStorageAutoConfiguration {

    @Bean(name = "AjCaptchaCacheService")
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnProperty(prefix = "customizer.infra.captcha", name = "cache-type", havingValue = "redis",
            matchIfMissing = true)
    public CaptchaCacheService captchaCacheService(StringRedisTemplate stringRedisTemplate) {
        CaptchaCacheService captchaCacheService = new AnJiCaptchaCacheService(stringRedisTemplate);
        CaptchaServiceFactory.cacheService.put(captchaCacheService.type(), captchaCacheService);
        return captchaCacheService;
    }
}
