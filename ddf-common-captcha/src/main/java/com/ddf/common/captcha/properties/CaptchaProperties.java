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

    /**
     * 验证码与二次校验凭证的默认过期时长（秒）
     */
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

    /**
     * 获取验证码过期时长（秒）；为 {@code null} 时回退 {@link #DEFAULT_KEY_EXPIRED_SECONDS}，非正数直接抛出异常。
     *
     * @return 合法的正整数过期秒数
     */
    public Integer getKeyExpiredSeconds() {
        if (keyExpiredSeconds == null) {
            return DEFAULT_KEY_EXPIRED_SECONDS;
        }
        if (keyExpiredSeconds <= 0) {
            throw new IllegalArgumentException("验证码过期时间 keyExpiredSeconds 必须大于 0: " + keyExpiredSeconds);
        }
        return keyExpiredSeconds;
    }

    /**
     * 设置验证码过期时长（秒）；传入 {@code null} 时回退 {@link #DEFAULT_KEY_EXPIRED_SECONDS}，非正数直接抛出异常。
     *
     * @param keyExpiredSeconds 过期秒数（可为空，非空时必须大于 0）
     */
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
