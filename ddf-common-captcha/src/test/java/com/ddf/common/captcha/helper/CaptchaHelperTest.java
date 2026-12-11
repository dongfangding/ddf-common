package com.ddf.common.captcha.helper;

import com.anji.captcha.service.CaptchaCacheService;
import com.anji.captcha.service.CaptchaService;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.captcha.CaptchaType;
import com.ddf.boot.common.api.model.captcha.request.CaptchaCheckRequest;
import com.ddf.boot.common.api.model.captcha.response.CaptchaCheckResult;
import com.ddf.common.captcha.constants.CaptchaErrorCode;
import com.ddf.common.captcha.event.CaptchaVerifyEvent;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.repository.CacheAdapter;
import com.google.code.kaptcha.impl.DefaultKaptcha;
import java.util.HashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link CaptchaHelper#check(CaptchaCheckRequest)} 校验逻辑回归测试。
 * <p>重点覆盖 TEXT/MATH 类型的安全修复：答案必须从缓存取出并比对，比对成功后删除缓存防重放。</p>
 *
 * @author snowball
 */
class CaptchaHelperTest {

    private static final String UUID = "RUNNING:CAPTCHA:unit-test";

    private CaptchaCacheService captchaCacheService;
    private CaptchaService captchaService;
    private CacheAdapter cacheAdapter;
    private ApplicationEventPublisher applicationEventPublisher;
    private CaptchaHelper captchaHelper;

    @BeforeEach
    void setUp() {
        captchaCacheService = mock(CaptchaCacheService.class);
        captchaService = mock(CaptchaService.class);
        cacheAdapter = mock(CacheAdapter.class);
        applicationEventPublisher = mock(ApplicationEventPublisher.class);
        captchaHelper = new CaptchaHelper(mock(DefaultKaptcha.class), mock(CaptchaProperties.class), captchaService,
                captchaCacheService, cacheAdapter, new HashMap<>(), applicationEventPublisher);
    }

    private CaptchaCheckRequest textRequest(String verifyCode) {
        return CaptchaCheckRequest.builder().uuid(UUID).verifyCode(verifyCode).captchaType(CaptchaType.TEXT).build();
    }

    @Test
    @DisplayName("TEXT 校验：正确 verifyCode 通过并删除缓存防重放")
    void shouldPassAndDeleteCacheOnCorrectTextCode() {
        when(captchaCacheService.get(UUID)).thenReturn("ABC");

        CaptchaCheckResult result = captchaHelper.check(textRequest("abc"));

        assertThat(result.getUuid()).isEqualTo(UUID);
        assertThat(result.getCaptchaVerification()).isNotBlank();

        // 答案比对通过后删除缓存，防重放
        verify(captchaCacheService).delete(UUID);
        // 生成二次校验凭证
        verify(cacheAdapter).setCaptchaVerification(eq(UUID), anyString());
        // TEXT 走缓存比对，不应调用三方滑动/点选校验
        verify(captchaService, never()).check(any());
        // 校验成功事件
        ArgumentCaptor<CaptchaVerifyEvent> eventCaptor = ArgumentCaptor.forClass(CaptchaVerifyEvent.class);
        verify(applicationEventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().isSuccess()).isTrue();
    }

    @Test
    @DisplayName("TEXT 校验：错误 verifyCode 抛 VERIFY_CODE_NOT_MAPPING 且不删除缓存")
    void shouldThrowOnWrongTextCodeAndKeepCache() {
        when(captchaCacheService.get(UUID)).thenReturn("ABC");

        assertThatThrownBy(() -> captchaHelper.check(textRequest("WRONG"))).isInstanceOfSatisfying(
                BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode()));

        // 答案比对失败不应删除缓存，也不应走三方校验
        verify(captchaCacheService, never()).delete(anyString());
        verify(captchaService, never()).check(any());

        // 校验失败事件
        ArgumentCaptor<CaptchaVerifyEvent> eventCaptor = ArgumentCaptor.forClass(CaptchaVerifyEvent.class);
        verify(applicationEventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().isSuccess()).isFalse();
    }

    @Test
    @DisplayName("TEXT 校验：缓存无答案抛 VERIFY_CODE_NOT_MAPPING")
    void shouldThrowWhenNoCachedAnswer() {
        when(captchaCacheService.get(UUID)).thenReturn(null);

        assertThatThrownBy(() -> captchaHelper.check(textRequest("ABC"))).isInstanceOfSatisfying(
                BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode()));

        verify(captchaCacheService, never()).delete(anyString());
    }

    @Test
    @DisplayName("TEXT 校验：缓存答案为空串同样抛异常")
    void shouldThrowWhenCachedAnswerBlank() {
        when(captchaCacheService.get(UUID)).thenReturn("");

        assertThatThrownBy(() -> captchaHelper.check(textRequest("ABC"))).isInstanceOfSatisfying(
                BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode()));

        verify(captchaCacheService, never()).delete(anyString());
    }
}
