package com.ddf.common.captcha.handler;

import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.api.model.captcha.response.CaptchaResult;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.storage.CaptchaStorage;
import com.google.code.kaptcha.impl.DefaultKaptcha;
import java.awt.image.BufferedImage;

/**
 * 图形字符验证码适配器（生成 + 校验闭环）。
 */
public class TextCaptchaHandler extends AbstractKaptchaCaptchaHandler {

    public TextCaptchaHandler(DefaultKaptcha defaultKaptcha, CaptchaProperties captchaProperties,
            CaptchaStorage captchaStorage, LocalIdGenerator localIdGenerator) {
        super(defaultKaptcha, captchaProperties, captchaStorage, localIdGenerator);
    }

    @Override
    public CaptchaType getCaptchaType() {
        return CaptchaType.TEXT;
    }

    @Override
    public CaptchaResult generate() {
        String text = kaptcha.createText();
        BufferedImage image = kaptcha.createImage(text);
        return buildAndStore(text, text, image);
    }
}
