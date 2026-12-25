package com.ddf.common.captcha.handler;

import com.anji.captcha.model.common.CaptchaTypeEnum;
import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaService;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.api.model.captcha.request.CaptchaCheckRequest;
import com.ddf.boot.common.api.model.captcha.response.CaptchaResult;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.common.captcha.constants.CaptchaErrorCode;
import java.util.Objects;
import org.apache.commons.lang3.StringUtils;

/**
 * AnJi 行为验证码适配器（覆盖点选文字 {@link CaptchaType#CLICK_WORDS} 与滑块拼图 {@link CaptchaType#PIC_SLIDE}）。
 *
 * @author snowball
 * @version 1.0
 */
public class AjCaptchaHandler implements CaptchaHandler {

    private static final String CAPTCHA_SUCCESS_CODE = "0000";

    private final CaptchaType captchaType;
    private final CaptchaTypeEnum ajType;
    private final CaptchaService captchaService;

    public AjCaptchaHandler(CaptchaType captchaType, CaptchaTypeEnum ajType, CaptchaService captchaService) {
        this.captchaType = Objects.requireNonNull(captchaType, "captchaType");
        this.ajType = Objects.requireNonNull(ajType, "ajType");
        this.captchaService = Objects.requireNonNull(captchaService, "captchaService");
    }

    @Override
    public CaptchaType getCaptchaType() {
        return captchaType;
    }

    @Override
    public CaptchaResult generate() {
        CaptchaVO vo = new CaptchaVO();
        vo.setCaptchaType(ajType.getCodeValue());
        ResponseModel model = captchaService.get(vo);
        if (model == null || !CAPTCHA_SUCCESS_CODE.equals(model.getRepCode()) || model.getRepData() == null) {
            throw buildCaptchaException(model);
        }
        CaptchaVO captchaVO = JsonUtil.toBean(JsonUtil.toJson(model.getRepData()), CaptchaVO.class);
        if (captchaVO == null) {
            throw buildCaptchaException(model);
        }
        CaptchaResult result = new CaptchaResult();
        result.setUuid(captchaVO.getToken());
        result.setOriginalImageBase64(captchaVO.getOriginalImageBase64());
        result.setImageBase64(captchaVO.getJigsawImageBase64());
        result.setWordList(captchaVO.getWordList());
        result.setVerifyCode(captchaVO.getPointJson());
        result.setWidth(310);
        result.setHeight(155);
        return result;
    }

    @Override
    public void verify(CaptchaCheckRequest request) {
        if (request == null) {
            throw new BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING);
        }
        CaptchaVO vo = new CaptchaVO();
        vo.setToken(request.getUuid());
        vo.setPointJson(request.getVerifyCode());
        vo.setCaptchaType(ajType.getCodeValue());
        ResponseModel checkResult = captchaService.check(vo);
        if (checkResult == null || !CAPTCHA_SUCCESS_CODE.equals(checkResult.getRepCode())) {
            throw buildCaptchaException(checkResult);
        }
    }

    private BusinessException buildCaptchaException(ResponseModel response) {
        String msg = response != null && StringUtils.isNotBlank(response.getRepMsg()) ? response.getRepMsg() :
                CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getBizMessage();
        return new BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode(), msg);
    }
}
