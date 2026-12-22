package com.ddf.common.captcha.handler;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.captcha.request.CaptchaCheckRequest;
import com.ddf.boot.common.api.model.captcha.response.CaptchaResult;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import com.ddf.common.captcha.constants.CaptchaErrorCode;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.properties.KaptchaProperties;
import com.ddf.common.captcha.storage.CaptchaStorage;
import com.google.code.kaptcha.impl.DefaultKaptcha;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import javax.imageio.ImageIO;
import org.apache.commons.lang3.StringUtils;
import org.springframework.util.FastByteArrayOutputStream;

/**
 * Kaptcha 图形类验证码共用基类（收口图片编码、Token 生成、答案写入与首次原子核销防重放/防暴力穷举）。
 *
 * @author snowball
 * @version 1.0
 */
public abstract class AbstractKaptchaCaptchaHandler implements CaptchaHandler {

    protected final DefaultKaptcha kaptcha;
    protected final CaptchaProperties captchaProperties;
    protected final CaptchaStorage captchaStorage;
    protected final LocalIdGenerator localIdGenerator;

    protected AbstractKaptchaCaptchaHandler(DefaultKaptcha kaptcha, CaptchaProperties captchaProperties,
            CaptchaStorage captchaStorage, LocalIdGenerator localIdGenerator) {
        this.kaptcha = Objects.requireNonNull(kaptcha, "kaptcha");
        this.captchaProperties = Objects.requireNonNull(captchaProperties, "captchaProperties");
        this.captchaStorage = Objects.requireNonNull(captchaStorage, "captchaStorage");
        this.localIdGenerator = Objects.requireNonNull(localIdGenerator, "localIdGenerator");
    }

    protected CaptchaResult buildAndStore(String verifyCode, String cacheAnswer, BufferedImage image) {
        KaptchaProperties kaptchaProperties = captchaProperties.getKaptcha();
        String tokenKey = captchaStorage.buildTokenKey(localIdGenerator.nextUniqueId());
        String normalizedAnswer = cacheAnswer == null ? null : cacheAnswer.toLowerCase(Locale.ROOT);
        captchaStorage.putAnswer(tokenKey, normalizedAnswer, captchaProperties.getKeyExpiredSeconds());

        CaptchaResult result = new CaptchaResult();
        result.setVerifyCode(verifyCode);
        result.setWidth(kaptchaProperties.getWidth());
        result.setHeight(kaptchaProperties.getHeight());
        result.setOriginalImageBase64(encodeImage(image));
        result.setUuid(tokenKey);
        return result;
    }

    @Override
    public void verify(CaptchaCheckRequest request) {
        if (request == null || !CaptchaStorage.isValidAnswerKey(request.getUuid())
                || StringUtils.isBlank(request.getVerifyCode())) {
            throw new BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING);
        }
        if (!captchaStorage.consumeAnswer(request.getUuid(), request.getVerifyCode())) {
            throw new BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING);
        }
    }

    private String encodeImage(BufferedImage image) {
        FastByteArrayOutputStream stream = new FastByteArrayOutputStream();
        try {
            ImageIO.write(image, "jpg", stream);
        } catch (IOException e) {
            throw new IllegalStateException("验证码生成失败", e);
        }
        return Base64.getEncoder().encodeToString(stream.toByteArray());
    }
}
