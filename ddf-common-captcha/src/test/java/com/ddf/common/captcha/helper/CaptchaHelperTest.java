package com.ddf.common.captcha.helper;

import com.anji.captcha.model.common.CaptchaTypeEnum;
import com.anji.captcha.model.common.ResponseModel;
import com.anji.captcha.model.vo.CaptchaVO;
import com.anji.captcha.service.CaptchaService;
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
import com.ddf.common.captcha.handler.AjCaptchaHandler;
import com.ddf.common.captcha.handler.CaptchaHandler;
import com.ddf.common.captcha.handler.MathCaptchaHandler;
import com.ddf.common.captcha.handler.TextCaptchaHandler;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.storage.CaptchaStorage;
import com.ddf.common.captcha.storage.LocalCaptchaStorage;
import com.google.code.kaptcha.impl.DefaultKaptcha;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link CaptchaHelper} 与 4 种对称 {@link com.ddf.common.captcha.handler.CaptchaHandler} 端到端纯内存测试。
 */
class CaptchaHelperTest {

    @Test
    void textAndMathShouldCompleteGenerateCheckSecondCheckAndPreventReplay() {
        InMemoryCaptchaStorage storage = new InMemoryCaptchaStorage();
        CaptchaProperties props = new CaptchaProperties();
        LocalIdGenerator idGen = new LocalIdGenerator(1L, 1L);

        DefaultKaptcha textKaptcha = mock(DefaultKaptcha.class);
        when(textKaptcha.createText()).thenReturn("Ab3D");
        when(textKaptcha.createImage("Ab3D")).thenReturn(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));

        DefaultKaptcha mathKaptcha = mock(DefaultKaptcha.class);
        when(mathKaptcha.createText()).thenReturn("2+3=?@5");
        when(mathKaptcha.createImage("2+3=?")).thenReturn(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));

        List<Object> events = new ArrayList<>();
        CaptchaHelper helper = new CaptchaHelper(
                List.of(
                        new TextCaptchaHandler(textKaptcha, props, storage, idGen),
                        new MathCaptchaHandler(mathKaptcha, props, storage, idGen)
                ),
                storage, props, idGen, events::add);

        // TEXT 生成并验证单冒号 Key
        CaptchaResult textRes = helper.generate(CaptchaRequest.builder().captchaType(CaptchaType.TEXT).build());
        assertThat(textRes.getUuid()).startsWith("RUNNING:CAPTCHA:").doesNotContain("::");
        assertThat(textRes.getOriginalImageBase64()).isNotBlank();

        // 一次校验（忽略大小写）成功并签发二次凭证
        CaptchaCheckRequest checkReq = CaptchaCheckRequest.builder()
                .captchaType(CaptchaType.TEXT)
                .uuid(textRes.getUuid())
                .verifyCode("ab3d")
                .build();
        CaptchaCheckResult checkRes = helper.check(checkReq);
        assertThat(checkRes.getCaptchaVerification()).isNotBlank();

        // 重放一次校验失败（答案已被删除）
        assertThatThrownBy(() -> helper.check(checkReq)).isInstanceOf(BusinessException.class);

        // 二次核销成功一次，重放失败
        CaptchaSecondCheckRequest secondReq = CaptchaSecondCheckRequest.builder()
                .uuid(textRes.getUuid())
                .captchaVerification(checkRes.getCaptchaVerification())
                .build();
        helper.serverSecondCheck(secondReq);
        assertThatThrownBy(() -> helper.serverSecondCheck(secondReq)).isInstanceOf(BusinessException.class);

        // MATH 生成与校验
        CaptchaResult mathRes = helper.generate(CaptchaRequest.builder().captchaType(CaptchaType.MATH).build());
        assertThat(mathRes.getVerifyCode()).isEqualTo("5");
        helper.check(CaptchaCheckRequest.builder()
                .captchaType(CaptchaType.MATH)
                .uuid(mathRes.getUuid())
                .verifyCode("5")
                .build());

        assertThat(events).hasSize(3);
        assertThat(((CaptchaVerifyEvent) events.get(0)).isSuccess()).isTrue();
        assertThat(((CaptchaVerifyEvent) events.get(1)).isSuccess()).isFalse();
        assertThat(((CaptchaVerifyEvent) events.get(2)).isSuccess()).isTrue();
    }

    @Test
    void clickWordsAndPicSlideShouldDelegateGenerateAndVerifyThroughAjHandler() {
        CaptchaService ajService = mock(CaptchaService.class);
        CaptchaVO vo = new CaptchaVO();
        vo.setToken("aj-token-1");
        vo.setOriginalImageBase64("orig");
        vo.setJigsawImageBase64("jigsaw");
        ResponseModel getOk = new ResponseModel();
        getOk.setRepCode("0000");
        getOk.setRepData(vo);
        when(ajService.get(any())).thenReturn(getOk);

        ResponseModel checkOk = new ResponseModel();
        checkOk.setRepCode("0000");
        ResponseModel checkFail = new ResponseModel();
        checkFail.setRepCode("6111");
        checkFail.setRepMsg("校验失败");
        when(ajService.check(any())).thenReturn(checkOk, checkFail);

        InMemoryCaptchaStorage storage = new InMemoryCaptchaStorage();
        CaptchaHelper helper = new CaptchaHelper(
                List.of(
                        new AjCaptchaHandler(CaptchaType.CLICK_WORDS, CaptchaTypeEnum.CLICKWORD, ajService),
                        new AjCaptchaHandler(CaptchaType.PIC_SLIDE, CaptchaTypeEnum.BLOCKPUZZLE, ajService)
                ),
                storage, new CaptchaProperties(), new LocalIdGenerator(1L, 1L), null);

        CaptchaResult generated = helper.generate(CaptchaRequest.builder().captchaType(CaptchaType.PIC_SLIDE).build());
        assertThat(generated.getUuid()).isEqualTo("aj-token-1");

        CaptchaCheckResult ok = helper.check(CaptchaCheckRequest.builder()
                .captchaType(CaptchaType.PIC_SLIDE).uuid("aj-token-1").verifyCode("{x:10}").build());
        assertThat(ok.getCaptchaVerification()).isNotBlank();

        assertThatThrownBy(() -> helper.check(CaptchaCheckRequest.builder()
                .captchaType(CaptchaType.CLICK_WORDS).uuid("aj-token-1").verifyCode("bad").build()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void kaptchaVerifyShouldRejectIllegalUuidPrefixAndVerificationSuffix() {
        CaptchaStorage storage = mock(CaptchaStorage.class);
        DefaultKaptcha kaptcha = mock(DefaultKaptcha.class);
        TextCaptchaHandler handler = new TextCaptchaHandler(kaptcha, new CaptchaProperties(),
                storage, new LocalIdGenerator(1L, 1L));

        List<String> illegalUuids = List.of(
                "",
                "   ",
                "user:session:1",
                CaptchaStorage.CAPTCHA_KEY_PREFIX,
                CaptchaStorage.CAPTCHA_KEY_PREFIX + ":",
                CaptchaStorage.CAPTCHA_KEY_PREFIX + ":   ",
                CaptchaStorage.CAPTCHA_KEY_PREFIX + ":abc:verification"
        );
        for (String illegalUuid : illegalUuids) {
            CaptchaCheckRequest req = CaptchaCheckRequest.builder()
                    .captchaType(CaptchaType.TEXT)
                    .uuid(illegalUuid)
                    .verifyCode("abcd")
                    .build();
            assertThatThrownBy(() -> handler.verify(req))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode());
        }
        assertThatThrownBy(() -> handler.verify(CaptchaCheckRequest.builder()
                .captchaType(CaptchaType.TEXT).uuid(null).verifyCode("abcd").build()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void ajGenerateShouldValidateResponseModelAndRepData() {
        CaptchaService ajService = mock(CaptchaService.class);
        AjCaptchaHandler handler = new AjCaptchaHandler(CaptchaType.PIC_SLIDE, CaptchaTypeEnum.BLOCKPUZZLE, ajService);

        when(ajService.get(any())).thenReturn(null);
        assertThatThrownBy(handler::generate)
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode());

        ResponseModel errorResp = new ResponseModel();
        errorResp.setRepCode("6111");
        errorResp.setRepMsg("底图加载失败");
        when(ajService.get(any())).thenReturn(errorResp);
        assertThatThrownBy(handler::generate)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("底图加载失败");

        ResponseModel emptyDataResp = new ResponseModel();
        emptyDataResp.setRepCode("0000");
        emptyDataResp.setRepData(null);
        emptyDataResp.setRepMsg("响应数据为空");
        when(ajService.get(any())).thenReturn(emptyDataResp);
        assertThatThrownBy(handler::generate)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("响应数据为空");
    }

    @Test
    void captchaHelperShouldKeepFirstRegisteredHandlerOnDuplicateType() {
        CaptchaHandler customHandler = mock(CaptchaHandler.class);
        when(customHandler.getCaptchaType()).thenReturn(CaptchaType.TEXT);
        CaptchaResult customResult = new CaptchaResult();
        customResult.setUuid("custom-uuid");
        when(customHandler.generate()).thenReturn(customResult);

        CaptchaHandler builtinHandler = mock(CaptchaHandler.class);
        when(builtinHandler.getCaptchaType()).thenReturn(CaptchaType.TEXT);

        CaptchaHelper helper = new CaptchaHelper(
                List.of(customHandler, builtinHandler),
                new InMemoryCaptchaStorage(), new CaptchaProperties(), new LocalIdGenerator(1L, 1L), null);

        CaptchaResult result = helper.generate(CaptchaRequest.builder().captchaType(CaptchaType.TEXT).build());
        assertThat(result.getUuid()).isEqualTo("custom-uuid");
    }

    @Test
    void getVerifyCodeByTokenShouldSupportBothRawTokenAndPrefixedTokenKey() {
        InMemoryCaptchaStorage storage = new InMemoryCaptchaStorage();
        CaptchaProperties props = new CaptchaProperties();
        LocalIdGenerator idGen = new LocalIdGenerator(1L, 1L);

        DefaultKaptcha textKaptcha = mock(DefaultKaptcha.class);
        when(textKaptcha.createText()).thenReturn("Ab3D");
        when(textKaptcha.createImage("Ab3D")).thenReturn(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));

        CaptchaHelper helper = new CaptchaHelper(
                List.of(new TextCaptchaHandler(textKaptcha, props, storage, idGen)),
                storage, props, idGen, null);

        CaptchaResult generated = helper.generate(CaptchaRequest.builder().captchaType(CaptchaType.TEXT).build());
        String fullKey = generated.getUuid();
        String rawId = fullKey.substring(CaptchaStorage.ANSWER_KEY_PREFIX.length());

        assertThat(helper.getVerifyCodeByToken(fullKey)).isEqualTo("ab3d");
        assertThat(helper.getVerifyCodeByToken(rawId)).isEqualTo("ab3d");
        assertThat(helper.getVerifyCodeByToken(null)).isNull();
    }

    @Test
    void checkAndServerSecondCheckShouldRejectNullRequestWithBusinessException() {
        CaptchaHelper helper = new CaptchaHelper(
                List.of(),
                new InMemoryCaptchaStorage(), new CaptchaProperties(), new LocalIdGenerator(1L, 1L), null);

        assertThatThrownBy(() -> helper.check(null))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode());

        assertThatThrownBy(() -> helper.serverSecondCheck(null))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode());
    }

    @Test
    void wrongAttemptShouldInvalidateTextCaptchaAndAjHandlerShouldRejectNullRequest() {
        LocalCaptchaStorage storage = new LocalCaptchaStorage();
        CaptchaProperties props = new CaptchaProperties();
        LocalIdGenerator idGen = new LocalIdGenerator(1L, 1L);

        DefaultKaptcha textKaptcha = mock(DefaultKaptcha.class);
        when(textKaptcha.createText()).thenReturn("Ab3D");
        when(textKaptcha.createImage("Ab3D")).thenReturn(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));

        CaptchaHelper helper = new CaptchaHelper(
                List.of(new TextCaptchaHandler(textKaptcha, props, storage, idGen)),
                storage, props, idGen, null);

        CaptchaResult generated = helper.generate(CaptchaRequest.builder().captchaType(CaptchaType.TEXT).build());
        // 首次输入错误即销毁答案，防暴力穷举
        assertThatThrownBy(() -> helper.check(CaptchaCheckRequest.builder()
                .captchaType(CaptchaType.TEXT).uuid(generated.getUuid()).verifyCode("WRONG").build()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> helper.check(CaptchaCheckRequest.builder()
                .captchaType(CaptchaType.TEXT).uuid(generated.getUuid()).verifyCode("Ab3D").build()))
                .isInstanceOf(BusinessException.class);

        // AjCaptchaHandler.verify(null) 应抛出业务异常而非 NPE
        AjCaptchaHandler ajHandler = new AjCaptchaHandler(
                CaptchaType.PIC_SLIDE, CaptchaTypeEnum.BLOCKPUZZLE, mock(CaptchaService.class));
        assertThatThrownBy(() -> ajHandler.verify(null))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(CaptchaErrorCode.VERIFY_CODE_NOT_MAPPING.getCode());
    }

    private static class InMemoryCaptchaStorage implements CaptchaStorage {
        private final Map<String, String> answers = new HashMap<>();
        private final Map<String, String> verifications = new HashMap<>();

        @Override
        public void putAnswer(String tokenKey, String answer, long expireSeconds) {
            answers.put(tokenKey, answer);
        }

        @Override
        public String getAnswer(String tokenKey) {
            return answers.get(tokenKey);
        }

        @Override
        public void deleteAnswer(String tokenKey) {
            answers.remove(tokenKey);
        }

        @Override
        public boolean consumeAnswer(String tokenKey, String expectedCode) {
            if (!CaptchaStorage.isValidAnswerKey(tokenKey) || expectedCode == null || expectedCode.isBlank()) {
                return false;
            }
            String cachedAnswer = answers.remove(tokenKey);
            return cachedAnswer != null && cachedAnswer.equalsIgnoreCase(expectedCode);
        }

        @Override
        public void putVerification(String uuid, String verification, long expireSeconds) {
            verifications.put(uuid, verification);
        }

        @Override
        public boolean consumeVerification(String uuid, String verification) {
            String stored = verifications.get(uuid);
            if (stored != null && stored.equals(verification)) {
                verifications.remove(uuid);
                return true;
            }
            return false;
        }
    }
}
