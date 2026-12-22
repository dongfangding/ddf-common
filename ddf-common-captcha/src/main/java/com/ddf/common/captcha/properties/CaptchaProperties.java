package com.ddf.common.captcha.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * <p>验证码自动注入类</p >
 *
 * @author Snowball
 * @version 1.0
 * @since 2021/03/02 15:07
 */
@Data
@ConfigurationProperties(prefix = "customizer.infra.captcha")
public class CaptchaProperties {

    public static final int DEFAULT_KEY_EXPIRED_SECONDS = 300;

    /**
     * 缓存类型redis/local/....
     */
    private AjCaptchaProperties.StorageType cacheType = AjCaptchaProperties.StorageType.redis;

    /**
     * 验证码缓存存在时间，单位秒
     */
    private Integer keyExpiredSeconds = DEFAULT_KEY_EXPIRED_SECONDS;

    /**
     * 基于谷歌Kaptcha的验证码属性类
     * 支持多种字符和数学计算验证码
     */
    private KaptchaProperties kaptcha = new KaptchaProperties();

    /**
     * 基于anji-captcha验证码属性类
     * 支持图片滑动和文字点击方式
     */
    private DefaultAjCaptchaProperties aj = new DefaultAjCaptchaProperties();

    public Integer getKeyExpiredSeconds() {
        if (keyExpiredSeconds == null) {
            return DEFAULT_KEY_EXPIRED_SECONDS;
        }
        if (keyExpiredSeconds <= 0) {
            throw new IllegalArgumentException("验证码过期时间 keyExpiredSeconds 必须大于 0: " + keyExpiredSeconds);
        }
        return keyExpiredSeconds;
    }

    public void setKeyExpiredSeconds(Integer keyExpiredSeconds) {
        if (keyExpiredSeconds == null) {
            this.keyExpiredSeconds = DEFAULT_KEY_EXPIRED_SECONDS;
            return;
        }
        if (keyExpiredSeconds <= 0) {
            throw new IllegalArgumentException("验证码过期时间 keyExpiredSeconds 必须大于 0: " + keyExpiredSeconds);
        }
        this.keyExpiredSeconds = keyExpiredSeconds;
    }
}
