package com.ddf.boot.common.mvc.exception200;

import com.ddf.boot.common.api.exception.BaseCallbackCode;
import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BaseException;
import com.ddf.boot.common.api.model.common.response.ResponseData;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartException;

/**
 * 全局异常拦截基类（保持业务侧继承 {@link CommonExceptionAdvice} 的无参扩展契约），
 * 实际异常编排全权委派给构造注入的深模块 {@link GlobalExceptionProcessor}。
 *
 * @author dongfang.ding on 2018/10/10
 */
@Slf4j
public abstract class AbstractExceptionHandler {

    private GlobalExceptionProcessor globalExceptionProcessor;

    protected AbstractExceptionHandler() {
    }

    protected AbstractExceptionHandler(GlobalExceptionProcessor globalExceptionProcessor) {
        this.globalExceptionProcessor = globalExceptionProcessor;
    }

    @Autowired
    protected void setGlobalExceptionProcessor(GlobalExceptionProcessor globalExceptionProcessor) {
        if (this.globalExceptionProcessor == null) {
            this.globalExceptionProcessor = globalExceptionProcessor;
        }
    }

    @ExceptionHandler(value = Exception.class)
    @ResponseBody
    public ResponseData<?> handlerException(Exception exception, HttpServletRequest httpServletRequest,
            HttpServletResponse response) {
        return Objects.requireNonNull(globalExceptionProcessor, "GlobalExceptionProcessor 未初始化")
                .handle(exception, httpServletRequest, response);
    }

    /**
     * 解析业务异常消息。
     */
    public static ExceptionResolveResult resolveExceptionMessage(Exception exception,
            ExceptionHandlerMapping exceptionHandlerMapping) {
        try {
            String exceptionCode = "";
            String subMessage = exception.getMessage();
            Object extra = null;
            Object[] formatParams = new Object[] {};
            String formatCode = "";
            String formatDefaultMessage = "";

            if (exception instanceof BaseException baseException) {
                return resolveBaseException(baseException);
            }
            if (exception instanceof IllegalArgumentException) {
                return fromErrorCode(BaseErrorCallbackCode.BAD_REQUEST);
            }
            if (exception instanceof MultipartException) {
                return fromErrorCode(BaseErrorCallbackCode.UPLOAD_FILE_ERROR);
            }
            if (exception instanceof BindException bindException) {
                return resolveBindException(bindException);
            }
            if (exception instanceof org.springframework.dao.DuplicateKeyException
                    || exception instanceof SQLIntegrityConstraintViolationException) {
                return fromErrorCode(BaseErrorCallbackCode.DUPLICATE_KEY);
            }
            if (exceptionHandlerMapping != null) {
                final BaseCallbackCode baseCallbackCode = exceptionHandlerMapping.resolveOtherException(exception);
                if (Objects.nonNull(baseCallbackCode)) {
                    return fromErrorCode(baseCallbackCode);
                }
            }
            return new ExceptionResolveResult(exceptionCode, formatCode, formatDefaultMessage, formatParams, subMessage,
                    extra);
        } catch (Exception e) {
            log.error("解析异常消息时失败, 原始异常消息={}", exception, e);
            return fromErrorCode(BaseErrorCallbackCode.SERVER_ERROR);
        }
    }

    private static ExceptionResolveResult resolveBaseException(BaseException baseException) {
        final BaseCallbackCode defaultCallbackCode = baseException.defaultCallback();
        if (baseException.isMaskErrorDetails()) {
            return new ExceptionResolveResult(defaultCallbackCode.getCode(), defaultCallbackCode.getCode(),
                    defaultCallbackCode.getBizMessage(), new Object[] {}, baseException.getDescription(),
                    null, false);
        }
        final BaseCallbackCode callbackCode = baseException.getBaseCallbackCode();
        final boolean useCallbackBizMessage = Objects.nonNull(callbackCode)
                && !Objects.equals(defaultCallbackCode, callbackCode);
        final String formatDefaultMessage = useCallbackBizMessage
                ? callbackCode.getBizMessage()
                : baseException.getDescription();
        // 当使用 baseException.getDescription() 作为兜底消息时，BaseException 构造函数已完成一次格式化；
        // 若 MessageSource 未命中，避免再次执行 MessageFormat 导致二次格式化或异常。
        final boolean defaultMessageAlreadyFormatted = !useCallbackBizMessage;
        return new ExceptionResolveResult(baseException.getCode(), baseException.getCode(), formatDefaultMessage,
                baseException.getParams(), baseException.getDescription(), baseException.getExtra(),
                defaultMessageAlreadyFormatted);
    }

    private static ExceptionResolveResult resolveBindException(BindException bindException) {
        final BindingResult result = bindException.getBindingResult();
        final String subMessage = result.getAllErrors().stream().map(ObjectError::getDefaultMessage)
                .collect(Collectors.joining(";"));
        final String formatCode = result.getAllErrors().isEmpty() ? ""
                : result.getAllErrors().get(0).getDefaultMessage();
        return new ExceptionResolveResult(BaseErrorCallbackCode.BAD_REQUEST.getCode(), formatCode,
                BaseErrorCallbackCode.BAD_REQUEST.getBizMessage(), new Object[] {}, subMessage, null);
    }

    private static ExceptionResolveResult fromErrorCode(BaseCallbackCode code) {
        return new ExceptionResolveResult(code.getCode(), code.getCode(), code.getBizMessage(), new Object[] {}, "",
                null);
    }

    public record ExceptionResolveResult(String exceptionCode, String formatCode, String formatDefaultMessage,
            Object[] formatParams, String subMessage, Object extra, boolean defaultMessageAlreadyFormatted) {

        public ExceptionResolveResult(String exceptionCode, String formatCode, String formatDefaultMessage,
                Object[] formatParams, String subMessage, Object extra) {
            this(exceptionCode, formatCode, formatDefaultMessage, formatParams, subMessage, extra, false);
        }
    }
}
