package com.ddf.boot.common.mvc.requestsign;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * <p>请求验签</p >
 *
 * @author snowball
 * @version 1.0
 * @since 2021/12/01 14:07
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequestSign {

    /**
     * 是否忽略验签（用于标注在类级 {@code @RequestSign} 控制器中的特定豁免方法上）
     */
    boolean ignore() default false;

    /**
     * 是否开启时间戳新鲜度窗口校验（校验 {@code |now - nonceTimestamp| <= nonceIntervalSeconds}）；
     * 注意：此选项仅做时间戳有效期校验，不包含单次 nonce 去重，如需严格防重放请在网关或业务层结合存储去重
     */
    boolean nonce() default false;

    /**
     * 允许的请求时间戳偏差窗口，单位秒，默认 60 秒
     */
    long nonceIntervalSeconds() default 60;
}
