package com.ddf.boot.common.mvc.exception200;

import com.ddf.boot.common.api.exception.BaseCallbackCode;
import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BaseException;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.common.request.RequestHeaderEnum;
import com.ddf.boot.common.api.model.common.response.ResponseData;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.event.GlobalExceptionEvent;
import com.ddf.boot.common.mvc.i18n.I18nMessageResolver;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link GlobalExceptionProcessor} 端到端纯内存行为测试：覆盖全异常管线、国际化、非数字 version_code 防护、
 * 网关头读取、takeOverException 短路与事件发布。
 */
class GlobalExceptionProcessorTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC);

    @Test
    void shouldResolveI18nTolerateInvalidVersionCodeReadGatewayHeadersAndPublishEvent() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage(BaseErrorCallbackCode.BAD_REQUEST.getCode(), Locale.ENGLISH, "Invalid request payload");

        GlobalProperties props = new GlobalProperties();
        List<Object> events = new ArrayList<>();

        GlobalExceptionProcessor processor = new GlobalExceptionProcessor(
                props, new I18nMessageResolver(source), null, null, events::add, FIXED_CLOCK);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/order");
        request.addHeader(RequestHeaderEnum.LANGUAGE.getName(), "en");
        request.addHeader(RequestHeaderEnum.VERSION_CODE.getName(), "not-a-number");
        request.addHeader(RequestHeaderEnum.USER_ID_FROM_GATEWAY.getName(), "gw-user-99");
        request.addHeader(RequestHeaderEnum.IS_GATEWAY_DISPATCH.getName(), "true");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseData<?> result = processor.handle(new IllegalArgumentException("bad arg"), request, response);

        assertThat(result.getCode()).isEqualTo(BaseErrorCallbackCode.BAD_REQUEST.getCode());
        assertThat(result.getMessage()).isEqualTo("Invalid request payload");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(events).hasSize(1);
        GlobalExceptionEvent event = (GlobalExceptionEvent) events.get(0);
        assertThat(event.getPayload().getVersionCode()).isEqualTo(0);
        assertThat(event.getPayload().getTimestamps()).isEqualTo(1_700_000_000_000L);
        assertThat(event.getPayload().getUid()).isEqualTo("gw-user-99");
        assertThat(event.getPayload().getIsGatewayDispatch()).isTrue();
        assertThat(event.getPayload().getHost()).isEqualTo(NetUtils.getLocalHostAddress(""));
    }

    @Test
    void shouldShortCircuitOnTakeOverAndSuppressEventForIgnoredExceptionClass() {
        GlobalProperties props = new GlobalProperties();
        props.setIgnoreLogExceptionClassName(List.of(BusinessException.class.getName()));
        List<Object> events = new ArrayList<>();

        ExceptionHandlerMapping mapping = new ExceptionHandlerMapping() {
            @Override
            public ResponseData<?> takeOverException(Exception exception) {
                return ResponseData.failure("CUSTOM_429", "throttled");
            }
        };

        GlobalExceptionProcessor processor = new GlobalExceptionProcessor(
                props, new I18nMessageResolver(new StaticMessageSource()), mapping, null, events::add, FIXED_CLOCK);

        ResponseData<?> result = processor.handle(
                new BusinessException("E1", "biz"), new MockHttpServletRequest("GET", "/api/pay"),
                new MockHttpServletResponse());

        assertThat(result.getCode()).isEqualTo("CUSTOM_429");
        assertThat(result.getMessage()).isEqualTo("throttled");
        // BusinessException 在忽略日志名单中，不发布异常告警事件
        assertThat(events).isEmpty();
    }

    @Test
    void shouldDefaultToEnglishLocaleWhenLanguageHeaderIsAbsent() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage(BaseErrorCallbackCode.BAD_REQUEST.getCode(), Locale.ENGLISH, "Bad request default EN");
        source.addMessage(BaseErrorCallbackCode.BAD_REQUEST.getCode(), Locale.CHINA, "请求参数错误");

        GlobalExceptionProcessor processor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(source), null, null, null, FIXED_CLOCK);

        MockHttpServletRequest requestWithoutLanguage = new MockHttpServletRequest("GET", "/api/default-locale");
        ResponseData<?> result = processor.handle(
                new IllegalArgumentException("bad"), requestWithoutLanguage, new MockHttpServletResponse());

        assertThat(result.getCode()).isEqualTo(BaseErrorCallbackCode.BAD_REQUEST.getCode());
        assertThat(result.getMessage()).isEqualTo("Bad request default EN");
    }

    @Test
    void shouldPopulateErrorCodeOnTakeOverEventPayload() {
        List<Object> events = new ArrayList<>();
        ExceptionHandlerMapping mapping = new ExceptionHandlerMapping() {
            @Override
            public ResponseData<?> takeOverException(Exception exception) {
                return ResponseData.failure("CUSTOM_429", "throttled");
            }
        };
        GlobalExceptionProcessor processor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(new StaticMessageSource()), mapping, null,
                events::add, FIXED_CLOCK);

        ResponseData<?> result = processor.handle(
                new IllegalStateException("rate limited"),
                new MockHttpServletRequest("GET", "/api/limit"),
                new MockHttpServletResponse());

        assertThat(result.getCode()).isEqualTo("CUSTOM_429");
        assertThat(events).hasSize(1);
        GlobalExceptionEvent event = (GlobalExceptionEvent) events.get(0);
        assertThat(event.getPayload().getErrorCode()).isEqualTo("CUSTOM_429");
        assertThat(event.getPayload().getErrorMessage()).isEqualTo("throttled");
    }

    @Test
    void shouldNotCrashOrDoubleFormatWhenBaseExceptionDescriptionContainsJsonOrQuotes() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("E_I18N_HIT", Locale.ENGLISH, "Translated order {0}: {1}");
        source.addMessage("E_MALFORMED_TMPL", Locale.ENGLISH, "Broken {invalid} template");

        GlobalExceptionProcessor processor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(source), null, null, null, FIXED_CLOCK);

        // baseCallbackCode == null 且未命中 MessageSource：禁止二次 MessageFormat，保留 JSON 和单引号与 {0}
        ResponseData<?> missJson = processor.handle(
                new BusinessException("E_MISS_JSON", "Order {0} payload {1}", "100", "{\"k\":\"v\"}"),
                new MockHttpServletRequest("POST", "/api/json"), new MockHttpServletResponse());
        assertThat(missJson.getCode()).isEqualTo("E_MISS_JSON");
        assertThat(missJson.getMessage()).isEqualTo("Order 100 payload {\"k\":\"v\"}");

        ResponseData<?> missQuotes = processor.handle(
                new BusinessException("E_MISS_QUOTES", "User {0} failed", "O'Brien {0}"),
                new MockHttpServletRequest("POST", "/api/quotes"), new MockHttpServletResponse());
        assertThat(missQuotes.getMessage()).isEqualTo("User O'Brien {0} failed");

        // baseCallbackCode == null 但命中 MessageSource：使用 args 格式化国际化模板
        ResponseData<?> hitI18n = processor.handle(
                new BusinessException("E_I18N_HIT", "Order {0}: {1}", "100", "{\"k\":\"v\"}"),
                new MockHttpServletRequest("POST", "/api/hit"), new MockHttpServletResponse());
        assertThat(hitI18n.getMessage()).isEqualTo("Translated order 100: {\"k\":\"v\"}");

        // baseCallbackCode != null 且未命中 MessageSource：按 bizMessage 模板正常格式化一次
        ResponseData<?> callbackMiss = processor.handle(
                new BusinessException(BaseErrorCallbackCode.FILL_PARAM_DEMO, "粉刷匠", "强"),
                new MockHttpServletRequest("POST", "/api/callback"), new MockHttpServletResponse());
        assertThat(callbackMiss.getMessage()).isEqualTo("我是一个粉刷匠， 粉刷本领强");

        // MessageSource 模板本身格式非法时安全降级返回原文，绝不抛 500
        ResponseData<?> malformed = processor.handle(
                new BusinessException("E_MALFORMED_TMPL", "Raw safe message {0}", "42"),
                new MockHttpServletRequest("POST", "/api/malformed"), new MockHttpServletResponse());
        assertThat(malformed.getCode()).isEqualTo("E_MALFORMED_TMPL");
        assertThat(malformed.getMessage()).isEqualTo("Raw safe message 42");
    }

    @Test
    void shouldMaskExtraAndParamsWhenExceptionMasksErrorDetails() {
        GlobalExceptionProcessor processor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(new StaticMessageSource()), null, null, null,
                FIXED_CLOCK);
        BaseException maskedException = new BaseException(
                Map.of("secret", "db-password"), BaseErrorCallbackCode.FILL_PARAM_DEMO,
                "secret-arg1", "secret-arg2") {
            @Override
            public BaseCallbackCode defaultCallback() {
                return BaseErrorCallbackCode.SERVER_ERROR;
            }

            @Override
            public boolean isMaskErrorDetails() {
                return true;
            }
        };

        ResponseData<?> result = processor.handle(
                maskedException,
                new MockHttpServletRequest("GET", "/api/secret"),
                new MockHttpServletResponse());

        assertThat(result.getCode()).isEqualTo(BaseErrorCallbackCode.SERVER_ERROR.getCode());
        assertThat(result.getMessage()).isEqualTo(BaseErrorCallbackCode.SERVER_ERROR.getBizMessage());
        assertThat(result.getExtra()).isNull();
        assertThat(result.getFormatParams()).isEmpty();
    }
}
