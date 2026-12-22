package com.ddf.common.captcha.handler;

import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.api.model.captcha.response.CaptchaResult;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import com.ddf.common.captcha.producer.MathKaptchaTextCreator;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.storage.CaptchaStorage;
import com.google.code.kaptcha.impl.DefaultKaptcha;
import java.awt.image.BufferedImage;

/**
 * 数学计算验证码适配器（生成 + 校验闭环）。
 */
public class MathCaptchaHandler extends AbstractKaptchaCaptchaHandler {

    public MathCaptchaHandler(DefaultKaptcha mathKaptcha, CaptchaProperties captchaProperties,
            CaptchaStorage captchaStorage, LocalIdGenerator localIdGenerator) {
        super(mathKaptcha, captchaProperties, captchaStorage, localIdGenerator);
    }

    @Override
    public CaptchaType getCaptchaType() {
        return CaptchaType.MATH;
    }

    @Override
    public CaptchaResult generate() {
        String text = kaptcha.createText();
        MathKaptchaTextCreator.Data parsed = MathKaptchaTextCreator.parse(text);
        BufferedImage image = kaptcha.createImage(parsed.getCalcCode());
        return buildAndStore(parsed.getCalcResult(), parsed.getCalcResult(), image);
    }
}
