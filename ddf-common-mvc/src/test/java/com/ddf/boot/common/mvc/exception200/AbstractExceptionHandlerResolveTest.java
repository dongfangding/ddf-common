package com.ddf.boot.common.mvc.exception200;

import com.ddf.boot.common.api.exception.BadRequestException;
import com.ddf.boot.common.api.exception.BaseCallbackCode;
import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BaseException;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.common.response.ResponseData;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.mvc.i18n.I18nMessageResolver;
import jakarta.validation.constraints.NotBlank;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;
import org.springframework.validation.ObjectError;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AbstractExceptionHandler.resolveExceptionMessage 测试
 *
 * @author Codex
 * @since 2026/04/20
 */
class AbstractExceptionHandlerResolveTest {

    @Test
    @DisplayName("BaseException 应按异常自身规则解析")
    void shouldResolveBaseException() {
        AbstractExceptionHandler.ExceptionResolveResult result = AbstractExceptionHandler.resolveExceptionMessage(
                new BadRequestException("字段不能为空"), null);

        assertEquals(BaseErrorCallbackCode.BAD_REQUEST.getCode(), result.exceptionCode());
        assertEquals(BaseErrorCallbackCode.BAD_REQUEST.getCode(), result.formatCode());
        assertEquals("字段不能为空", result.subMessage());
        assertNotNull(result.formatDefaultMessage());
    }

    @Test
    @DisplayName("IllegalArgumentException 应映射为 BAD_REQUEST")
    void shouldResolveIllegalArgumentExceptionAsBadRequest() {
        AbstractExceptionHandler.ExceptionResolveResult result = AbstractExceptionHandler.resolveExceptionMessage(
                new IllegalArgumentException("参数非法"), null);

        assertEquals(BaseErrorCallbackCode.BAD_REQUEST.getCode(), result.exceptionCode());
        assertEquals("", result.subMessage());
    }

    @Test
    @DisplayName("BindException 应拼接校验消息并映射为 BAD_REQUEST")
    void shouldResolveBindException() {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new DemoParam(), "demoParam");
        bindingResult.addError(new ObjectError("demoParam", "name不能为空"));
        bindingResult.addError(new ObjectError("demoParam", "age不能为空"));
        BindException bindException = new BindException(bindingResult);

        AbstractExceptionHandler.ExceptionResolveResult result = AbstractExceptionHandler.resolveExceptionMessage(
                bindException, null);

        assertEquals(BaseErrorCallbackCode.BAD_REQUEST.getCode(), result.exceptionCode());
        assertEquals("name不能为空", result.formatCode());
        assertEquals("name不能为空;age不能为空", result.subMessage());
    }

    @Test
    @DisplayName("唯一约束异常应映射为 DUPLICATE_KEY")
    void shouldResolveDuplicateKeyExceptions() {
        AbstractExceptionHandler.ExceptionResolveResult springResult = AbstractExceptionHandler.resolveExceptionMessage(
                new DuplicateKeyException("duplicate"), null);
        assertEquals(BaseErrorCallbackCode.DUPLICATE_KEY.getCode(), springResult.exceptionCode());

        AbstractExceptionHandler.ExceptionResolveResult sqlResult = AbstractExceptionHandler.resolveExceptionMessage(
                new SQLIntegrityConstraintViolationException("duplicate"), null);
        assertEquals(BaseErrorCallbackCode.DUPLICATE_KEY.getCode(), sqlResult.exceptionCode());
    }

    @Test
    @DisplayName("扩展映射器可解析其它异常")
    void shouldResolveOtherExceptionFromMapping() {
        ExceptionHandlerMapping mapping = new ExceptionHandlerMapping() {
            @Override
            public BaseCallbackCode resolveOtherException(Exception exception) {
                if (exception instanceof IllegalStateException) {
                    return BaseErrorCallbackCode.REQUEST_TOO_MANY;
                }
                return null;
            }
        };

        AbstractExceptionHandler.ExceptionResolveResult result = AbstractExceptionHandler.resolveExceptionMessage(
                new IllegalStateException("busy"), mapping);

        assertEquals(BaseErrorCallbackCode.REQUEST_TOO_MANY.getCode(), result.exceptionCode());
        assertEquals(BaseErrorCallbackCode.REQUEST_TOO_MANY.getBizMessage(), result.formatDefaultMessage());
    }

    @Test
    @DisplayName("未识别异常应保留原始消息作为子消息")
    void shouldKeepOriginalMessageForUnknownException() {
        AbstractExceptionHandler.ExceptionResolveResult result = AbstractExceptionHandler.resolveExceptionMessage(
                new RuntimeException("unknown-error"), null);

        assertEquals("", result.exceptionCode());
        assertEquals("unknown-error", result.subMessage());
    }

    @Test
    @DisplayName("构造显式传入 GlobalExceptionProcessor 后不应被 setter 覆盖")
    void shouldNotOverwriteConstructorInjectedProcessorViaSetter() {
        ExceptionHandlerMapping customMapping = new ExceptionHandlerMapping() {
            @Override
            public ResponseData<?> takeOverException(Exception exception) {
                return ResponseData.failure("CUSTOM_CODE", "from-constructor-processor");
            }
        };
        GlobalExceptionProcessor customProcessor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(new StaticMessageSource()), customMapping, null, null);
        GlobalExceptionProcessor springDefaultProcessor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(new StaticMessageSource()), null, null, null);

        AbstractExceptionHandler handler = new AbstractExceptionHandler(customProcessor) {
        };
        handler.setGlobalExceptionProcessor(springDefaultProcessor);

        ResponseData<?> response = handler.handlerException(
                new RuntimeException("boom"), new MockHttpServletRequest("GET", "/test"), new MockHttpServletResponse());
        assertEquals("CUSTOM_CODE", response.getCode());
        assertEquals("from-constructor-processor", response.getMessage());
    }

    @Test
    @DisplayName("无参构造子类应支持通过 setter 注入默认 GlobalExceptionProcessor")
    void shouldAcceptSetterInjectionWhenUsingNoArgConstructor() {
        GlobalExceptionProcessor defaultProcessor = new GlobalExceptionProcessor(
                new GlobalProperties(), new I18nMessageResolver(new StaticMessageSource()), null, null, null);
        AbstractExceptionHandler handler = new AbstractExceptionHandler() {
        };
        handler.setGlobalExceptionProcessor(defaultProcessor);

        ResponseData<?> response = handler.handlerException(
                new IllegalArgumentException("bad"), new MockHttpServletRequest("GET", "/test"),
                new MockHttpServletResponse());
        assertEquals(BaseErrorCallbackCode.BAD_REQUEST.getCode(), response.getCode());
    }

    @Test
    @DisplayName("isMaskErrorDetails 为 true 时必须屏蔽 formatParams 与 extra 避免内部信息泄露")
    void shouldStripFormatParamsAndExtraWhenMaskErrorDetailsIsTrue() {
        BaseException exception = new BaseException(
                Map.of("sql", "select * from secret"),
                BaseErrorCallbackCode.FILL_PARAM_DEMO,
                "internal-host", "secret-token") {
            @Override
            public BaseCallbackCode defaultCallback() {
                return BaseErrorCallbackCode.SERVER_ERROR;
            }

            @Override
            public boolean isMaskErrorDetails() {
                return true;
            }
        };

        AbstractExceptionHandler.ExceptionResolveResult result =
                AbstractExceptionHandler.resolveExceptionMessage(exception, null);

        assertEquals(BaseErrorCallbackCode.SERVER_ERROR.getCode(), result.exceptionCode());
        assertEquals(BaseErrorCallbackCode.SERVER_ERROR.getBizMessage(), result.formatDefaultMessage());
        assertEquals(0, result.formatParams().length);
        assertNull(result.extra());
    }

    @Test
    @DisplayName("BaseException 无 callbackCode 时标记 defaultMessageAlreadyFormatted 为 true，有 callbackCode 时为 false")
    void shouldMarkDefaultMessageAlreadyFormattedOnlyWhenUsingDescriptionFallback() {
        AbstractExceptionHandler.ExceptionResolveResult rawResult = AbstractExceptionHandler.resolveExceptionMessage(
                new BusinessException("E_CUSTOM", "Order {0} failed", "100"), null);
        assertTrue(rawResult.defaultMessageAlreadyFormatted());
        assertEquals("Order 100 failed", rawResult.formatDefaultMessage());

        AbstractExceptionHandler.ExceptionResolveResult callbackResult = AbstractExceptionHandler.resolveExceptionMessage(
                new BusinessException(BaseErrorCallbackCode.FILL_PARAM_DEMO, "粉刷匠", "强"), null);
        assertFalse(callbackResult.defaultMessageAlreadyFormatted());
        assertEquals(BaseErrorCallbackCode.FILL_PARAM_DEMO.getBizMessage(), callbackResult.formatDefaultMessage());
    }

    @Test
    @DisplayName("setGlobalExceptionProcessor 应为 protected 且使用强依赖 @Autowired")
    void shouldDeclareProtectedRequiredAutowiredSetter() throws NoSuchMethodException {
        Method setter = AbstractExceptionHandler.class.getDeclaredMethod(
                "setGlobalExceptionProcessor", GlobalExceptionProcessor.class);
        assertTrue(Modifier.isProtected(setter.getModifiers()));
        Autowired autowired = setter.getAnnotation(Autowired.class);
        assertNotNull(autowired);
        assertTrue(autowired.required());
    }

    /**
     * 演示参数
     */
    static class DemoParam {
        @NotBlank
        private String name;
    }
}
