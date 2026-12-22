package com.ddf.boot.common.mvc.exception200;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.exceptions.ExceptionUtil;
import com.ddf.boot.common.api.exception.AlarmException;
import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.model.common.SupportedLanguage;
import com.ddf.boot.common.api.model.common.request.RequestHeaderEnum;
import com.ddf.boot.common.api.model.common.response.ResponseData;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.event.GlobalExceptionEvent;
import com.ddf.boot.common.core.event.GlobalExceptionEventPayload;
import com.ddf.boot.common.core.helper.EnvironmentHelper;
import com.ddf.boot.common.api.consts.AlarmLog;
import com.ddf.boot.common.mvc.i18n.I18nMessageResolver;
import com.ddf.boot.common.mvc.util.WebUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.lang.Nullable;

/**
 * 全局异常编排处理器（深模块）：构造显式注入配置、国际化解析器、扩展映射与事件发布器，
 * 统一承担脱敏日志、接管短路、多语种错误文案渲染与 {@link GlobalExceptionEvent} 发布，
 * 可直接通过 {@code MockHttpServletRequest} 全链路单测。
 *
 * @author snowball
 * @version 1.0
 */
@Slf4j
public class GlobalExceptionProcessor {

    private static final Locale DEFAULT_LOCALE = Locale.ENGLISH;
    private static final String DEFAULT_BOOLEAN = "false";
    private static final int MAX_BODY_LOG_LENGTH = 200;

    private final GlobalProperties globalProperties;
    private final I18nMessageResolver i18nMessageResolver;
    @Nullable
    private final ExceptionHandlerMapping exceptionHandlerMapping;
    @Nullable
    private final EnvironmentHelper environmentHelper;
    @Nullable
    private final ApplicationEventPublisher applicationEventPublisher;
    private final Clock clock;

    /**
     * 使用全局默认时钟 {@link DateUtils#CLOCK} 构造全局异常处理器。
     *
     * @param globalProperties 全局配置属性
     * @param i18nMessageResolver 国际化消息解析器
     * @param exceptionHandlerMapping 可选业务异常映射与接管扩展点
     * @param environmentHelper 可选环境辅助组件
     * @param applicationEventPublisher 可选 Spring 事件发布器
     */
    public GlobalExceptionProcessor(GlobalProperties globalProperties, I18nMessageResolver i18nMessageResolver,
            @Nullable ExceptionHandlerMapping exceptionHandlerMapping,
            @Nullable EnvironmentHelper environmentHelper,
            @Nullable ApplicationEventPublisher applicationEventPublisher) {
        this(globalProperties, i18nMessageResolver, exceptionHandlerMapping, environmentHelper,
                applicationEventPublisher, DateUtils.CLOCK);
    }

    /**
     * 使用自定义时钟构造全局异常处理器（便于单元测试固定异常事件时间戳）。
     *
     * @param globalProperties 全局配置属性
     * @param i18nMessageResolver 国际化消息解析器
     * @param exceptionHandlerMapping 可选业务异常映射与接管扩展点
     * @param environmentHelper 可选环境辅助组件
     * @param applicationEventPublisher 可选 Spring 事件发布器
     * @param clock 时钟实例，不能为空
     */
    public GlobalExceptionProcessor(GlobalProperties globalProperties, I18nMessageResolver i18nMessageResolver,
            @Nullable ExceptionHandlerMapping exceptionHandlerMapping,
            @Nullable EnvironmentHelper environmentHelper,
            @Nullable ApplicationEventPublisher applicationEventPublisher, Clock clock) {
        this.globalProperties = Objects.requireNonNull(globalProperties, "globalProperties");
        this.i18nMessageResolver = Objects.requireNonNull(i18nMessageResolver, "i18nMessageResolver");
        this.exceptionHandlerMapping = exceptionHandlerMapping;
        this.environmentHelper = environmentHelper;
        this.applicationEventPublisher = applicationEventPublisher;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * 处理一次 Web 请求异常并返回统一 {@link ResponseData}。
     */
    public ResponseData<?> handle(Exception exception, HttpServletRequest request, HttpServletResponse response) {
        String body = WebUtil.readBody(request);
        String uri = request.getRequestURI();
        String queryString = request.getQueryString();
        Map<String, String> clientHeaderMap = RequestHeaderEnum.resolveClientHeaders(request);

        boolean shouldTriggerExceptionEvent = logException(exception, uri, queryString, clientHeaderMap, body);
        if (exception instanceof AlarmException) {
            AlarmLog.error("全局异常捕获到告警异常， 请求{}，异常堆栈: ", uri, exception);
        }

        GlobalExceptionEventPayload payload = buildPayload(uri, request, clientHeaderMap, body);

        if (exceptionHandlerMapping != null) {
            exceptionHandlerMapping.notifyException(request, exception);
            ResponseData<?> takenOver = exceptionHandlerMapping.takeOverException(exception);
            if (takenOver != null) {
                payload.setErrorCode(takenOver.getCode());
                payload.setErrorMessage(takenOver.getMessage());
                publishEventIfNeeded(shouldTriggerExceptionEvent, payload);
                return takenOver;
            }
        }

        Locale locale = resolveLocale(request);
        AbstractExceptionHandler.ExceptionResolveResult resolveResult =
                AbstractExceptionHandler.resolveExceptionMessage(exception, exceptionHandlerMapping);

        String exceptionCode = resolveResult.exceptionCode();
        String formatDefaultMessage = resolveResult.formatDefaultMessage();
        boolean formatDefault = !resolveResult.defaultMessageAlreadyFormatted();
        if (StringUtils.isBlank(exceptionCode)) {
            exceptionCode = BaseErrorCallbackCode.SERVER_ERROR.getCode();
            formatDefaultMessage = BaseErrorCallbackCode.SERVER_ERROR.getBizMessage();
            formatDefault = true;
        }

        String finalMessage = i18nMessageResolver.getMessage(
                StringUtils.defaultIfBlank(resolveResult.formatCode(), exceptionCode),
                resolveResult.formatParams(),
                formatDefaultMessage,
                locale,
                true,
                formatDefault);
        if (StringUtils.isBlank(finalMessage)) {
            finalMessage = i18nMessageResolver.getMessage(
                    BaseErrorCallbackCode.SERVER_ERROR.getCode(),
                    null,
                    BaseErrorCallbackCode.SERVER_ERROR.getBizMessage(),
                    locale,
                    false);
            if (StringUtils.isBlank(finalMessage)) {
                finalMessage = BaseErrorCallbackCode.SERVER_ERROR.getBizMessage();
            }
        }

        payload.setErrorCode(exceptionCode);
        payload.setErrorMessage(ExceptionUtil.stacktraceToString(exception));
        publishEventIfNeeded(shouldTriggerExceptionEvent, payload);

        return ResponseData.failure(exceptionCode, finalMessage, resolveResult.subMessage(),
                resolveResult.extra(), resolveResult.formatParams());
    }

    private void publishEventIfNeeded(boolean shouldPublish, GlobalExceptionEventPayload payload) {
        if (shouldPublish && applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(new GlobalExceptionEvent(this, payload));
        }
    }

    private boolean logException(Exception exception, String uri, String queryString,
            Map<String, String> clientHeaderMap, String body) {
        List<String> ignoreLogExceptionClassName = globalProperties.getIgnoreLogExceptionClassName();
        String exceptionClassName = exception.getClass().getName();
        if (CollUtil.isEmpty(ignoreLogExceptionClassName)
                || !ignoreLogExceptionClassName.contains(exceptionClassName)) {
            log.error(
                    "全局异常捕获到请求异常， url = {}, 请求参数: queryString = {}, body = {}, clientHeaders = {}, 异常堆栈: ",
                    uri, queryString, maskBody(body), maskHeaders(clientHeaderMap), exception);
            return true;
        }
        log.info("全局异常捕获到请求异常， url = {}, 请求参数: params = {}, body = {}, clientHeaders = {}, 异常堆栈: ",
                uri, queryString, maskBody(body), maskHeaders(clientHeaderMap), exception);
        return false;
    }

    private String maskBody(String body) {
        if (StringUtils.isBlank(body)) {
            return "";
        }
        if (body.length() <= MAX_BODY_LOG_LENGTH) {
            return body;
        }
        return body.substring(0, MAX_BODY_LOG_LENGTH) + "...(截断, 原长度=" + body.length() + ")";
    }

    private Map<String, String> maskHeaders(Map<String, String> headers) {
        if (CollUtil.isEmpty(headers)) {
            return Collections.emptyMap();
        }
        Map<String, String> masked = new LinkedHashMap<>(headers.size());
        headers.forEach((k, v) -> masked.put(k, maskValue(v)));
        return masked;
    }

    private String maskValue(String value) {
        if (StringUtils.isBlank(value)) {
            return value;
        }
        if (value.length() <= 4) {
            return "***";
        }
        return value.substring(0, 2) + "***" + value.substring(value.length() - 2);
    }

    private GlobalExceptionEventPayload buildPayload(String uri, HttpServletRequest request,
            Map<String, String> clientHeaderMap, String body) {
        GlobalExceptionEventPayload payload = new GlobalExceptionEventPayload();
        payload.setUrl(uri);
        payload.setParameterMap(request.getParameterMap());
        payload.setBody(body);
        payload.setHost(NetUtils.getLocalHostAddress(""));
        payload.setApplicationName(environmentHelper != null ? environmentHelper.getApplicationName() : "");
        payload.setProfile(environmentHelper != null ? environmentHelper.getProfileStr() : "");
        payload.setTimestamps(clock.millis());
        payload.setImei(clientHeaderMap.get(RequestHeaderEnum.IMEI.getName()));
        payload.setOs(clientHeaderMap.get(RequestHeaderEnum.OS.getName()));
        payload.setUid(request.getHeader(RequestHeaderEnum.USER_ID_FROM_GATEWAY.getName()));
        payload.setIsGatewayDispatch(Boolean.parseBoolean(
                StringUtils.defaultIfBlank(request.getHeader(RequestHeaderEnum.IS_GATEWAY_DISPATCH.getName()),
                        DEFAULT_BOOLEAN)));
        payload.setVersionCode(parseVersionCode(clientHeaderMap.get(RequestHeaderEnum.VERSION_CODE.getName())));
        payload.setClientHeaderMap(clientHeaderMap);
        return payload;
    }

    private static int parseVersionCode(@Nullable String raw) {
        if (StringUtils.isBlank(raw)) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private Locale resolveLocale(HttpServletRequest request) {
        String appLanguage = request.getHeader(RequestHeaderEnum.LANGUAGE.getName());
        if (StringUtils.isNotBlank(appLanguage)) {
            return SupportedLanguage.resolveLocale(appLanguage, DEFAULT_LOCALE);
        }
        return DEFAULT_LOCALE;
    }
}
