package com.ddf.common.captcha.config;

import com.ddf.common.captcha.properties.AjCaptchaProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;


@AutoConfiguration(afterName = "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration")
@EnableConfigurationProperties(AjCaptchaProperties.class)
@ComponentScan("com.anji.captcha")
@Import({AjCaptchaStorageAutoConfiguration.class, AjCaptchaServiceAutoConfiguration.class})
public class AjCaptchaAutoConfiguration {
}
