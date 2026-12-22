package com.ddf.common.captcha.handler;

import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.api.model.captcha.request.CaptchaCheckRequest;
import com.ddf.boot.common.api.model.captcha.response.CaptchaResult;

/**
 * 对称验证码处理策略 seam：同一实现闭环承担「生成」与「一次校验」，彻底消除生成/校验割裂。
 *
 * @author snowball
 * @version 1.0
 */
public interface CaptchaHandler {

    /**
     * 支持的验证码类型。
     */
    CaptchaType getCaptchaType();

    /**
     * 生成验证码并写入存储。
     */
    CaptchaResult generate();

    /**
     * 校验一次提交的验证码答案；不匹配时抛出业务异常。
     */
    void verify(CaptchaCheckRequest request);
}
