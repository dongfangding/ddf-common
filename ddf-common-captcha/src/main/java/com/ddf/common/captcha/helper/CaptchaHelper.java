package com.ddf.common.captcha.helper;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.api.model.captcha.request.CaptchaCheckRequest;
import com.ddf.boot.common.api.model.captcha.request.CaptchaRequest;
import com.ddf.boot.common.api.model.captcha.request.CaptchaSecondCheckRequest;
import com.ddf.boot.common.api.model.captcha.response.CaptchaCheckResult;
import com.ddf.boot.common.api.model.captcha.response.CaptchaResult;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import com.ddf.common.captcha.constants.CaptchaErrorCode;
import com.ddf.common.captcha.event.CaptchaVerifyEvent;
import com.ddf.common.captcha.handler.CaptchaHandler;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.storage.CaptchaStorage;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.lang.Nullable;

/**
 * 验证码统一门面（深模块）：完全隐藏第三方 Kaptcha 与 AnJi 类型细节，
 * 仅依赖对称策略表 {@link CaptchaHandler}、统一存储 {@link CaptchaStorage}、发号器与事件发布器。
 *
 * @author Snowball
 * @version 1.0
 */
@Slf4j
public class CaptchaHelper {

    private final Map<CaptchaType, CaptchaHandler> handlerMap;
    private final CaptchaStorage captchaStorage;
    private final CaptchaProperties captchaProperties;
    private final LocalIdGenerator localIdGenerator;
    @Nullable
    private final ApplicationEventPublisher applicationEventPublisher;

    public CaptchaHelper(List<CaptchaHandler> handlers, CaptchaStorage captchaStorage,
            CaptchaProperties captchaProperties, LocalIdGenerator localIdGenerator,
            @Nullable ApplicationEventPublisher applicationEventPublisher) {
        Map<CaptchaType, CaptchaHandler> map = new EnumMap<>(CaptchaType.class);
        if (handlers != null) {
            for (CaptchaHandler handler : handlers) {
                CaptchaHandler existing = map.putIfAbsent(handler.getCaptchaType(), handler);
                if (existing != null) {
                    log.warn("检测到重复的 CaptchaHandler 注册，type={}，保留先注册实现={}，忽略实现={}",
                            handler.getCaptchaType(), existing.getClass().getName(), handler.getClass().getName());
                }
            }
        }
        this.handlerMap = Map.copyOf(map);
        this.captchaStorage = Objects.requireNonNull(captchaStorage, "captchaStorage");
        this.captchaProperties = Objects.requireNonNull(captchaProperties, "captchaProperties");
        this.localIdGenerator = Objects.requireNonNull(localIdGenerator, "localIdGenerator");
        this.applicationEventPublisher = applicationEventPublisher;
    }

    /**
     * 按验证码类型路由至对应 {@link CaptchaHandler} 生成验证码。
     */
    public CaptchaResult generate(CaptchaRequest captchaRequest) {
        CaptchaType type =
                (captchaRequest != null && captchaRequest.getCaptchaType() != null) ? captchaRequest.getCaptchaType() :
                        CaptchaType.MATH;
        return requireHandler(type).generate();
    }

    /**
     * 一次校验验证码，成功后签发二次校验凭证并发布校验事件。
     */
    public CaptchaCheckResult check(CaptchaCheckRequest request) {
        if (request == null) {
            throw new BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING);
        }
        try {
            CaptchaType type = request.getCaptchaType() != null ? request.getCaptchaType() : CaptchaType.MATH;
            requireHandler(type).verify(request);
            String captchaVerification = localIdGenerator.nextUniqueId();
            captchaStorage.putVerification(request.getUuid(), captchaVerification,
                    captchaProperties.getKeyExpiredSeconds());
            publishEvent(request.getUuid(), true);
            return CaptchaCheckResult.builder()
                    .uuid(request.getUuid())
                    .captchaVerification(captchaVerification)
                    .build();
        } catch (BusinessException e) {
            publishEvent(request.getUuid(), false);
            throw e;
        }
    }

    /**
     * 服务端二次校验（原子校验并删除凭证防重放）。
     */
    public void serverSecondCheck(CaptchaSecondCheckRequest request) {
        if (request == null || !captchaStorage.consumeVerification(request.getUuid(),
                request.getCaptchaVerification())) {
            throw new BusinessException(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING);
        }
    }

    /**
     * 按原始 token ID 或完整 tokenKey 查询答案（测试或诊断用）。
     */
    public String getVerifyCodeByToken(String token) {
        if (token == null) {
            return null;
        }
        String tokenKey = token.startsWith(CaptchaStorage.ANSWER_KEY_PREFIX) ? token : captchaStorage.buildTokenKey(
                token);
        return captchaStorage.getAnswer(tokenKey);
    }

    private CaptchaHandler requireHandler(CaptchaType type) {
        CaptchaHandler handler = handlerMap.get(type);
        if (handler == null) {
            throw new IllegalArgumentException("不支持的验证码类型: " + type);
        }
        return handler;
    }

    private void publishEvent(String uuid, boolean success) {
        if (applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(new CaptchaVerifyEvent(this, uuid, success));
        }
    }
}
