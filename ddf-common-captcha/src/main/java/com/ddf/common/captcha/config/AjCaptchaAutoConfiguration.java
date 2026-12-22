package com.ddf.common.captcha.config;

import com.ddf.common.captcha.properties.AjCaptchaProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;


/**
 * AJ-Captcha 行为验证码自动配置入口：在 Redis 自动配置之后注册缓存桥接与行为验证码服务。
 *
 * @author Snowball
 * @version 1.0
 */
@AutoConfiguration(afterName = "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration")
@EnableConfigurationProperties(AjCaptchaProperties.class)
@ComponentScan("com.anji.captcha")
@Import({AjCaptchaStorageAutoConfiguration.class, AjCaptchaServiceAutoConfiguration.class})
public class AjCaptchaAutoConfiguration {
}
