package com.ddf.boot.common.authentication.filter;

import com.ddf.boot.common.api.enums.OsEnum;
import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BaseException;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.exception.ServerErrorException;
import com.ddf.boot.common.api.exception.UnauthorizedException;
import com.ddf.boot.common.api.model.authentication.AuthenticateCheckResult;
import com.ddf.boot.common.api.model.authentication.UserClaim;
import com.ddf.boot.common.api.model.common.dto.RequestContext;
import com.ddf.boot.common.api.model.common.request.RequestHeaderEnum;
import com.ddf.boot.common.api.model.common.response.ResponseData;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.api.util.UserContextUtil;
import com.ddf.boot.common.authentication.config.AuthenticationProperties;
import com.ddf.boot.common.authentication.consts.AuthenticateConstant;
import com.ddf.boot.common.authentication.interfaces.TokenCustomizeCheckService;
import com.ddf.boot.common.authentication.interfaces.UserClaimService;
import com.ddf.boot.common.core.authentication.TokenGenerator;
import com.ddf.boot.common.core.crypto.RequestSignatureVerifier;
import com.ddf.boot.common.core.event.LoginFailureEvent;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import com.ddf.boot.common.core.util.GlobalAntMatcher;
import com.ddf.boot.common.mvc.util.WebUtil;
import com.google.common.collect.Lists;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.MDC;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.lang.Nullable;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 认证拦截器：统一编排路径白名单、必传客户端头校验、Token 解析与定制校验、
 * 防重放与请求验签（委派 {@link RequestSignatureVerifier}）及请求/MDC 上下文装配。
 *
 * @author dongfang.ding
 * @since 2019-12-07 16:45
 */
@Slf4j
public class AuthenticateTokenFilter implements HandlerInterceptor {

    public static final String BEAN_NAME = "authenticateTokenFilter";

    private static final int DEFAULT_TIME_FORCE_CHECK_DIFF_MINUTE = 10;

    private static final List<String> SYSTEM_IGNORE_PATH = Collections.unmodifiableList(Lists.newArrayList("/error"));

    private final UserClaimService userClaimService;
    private final TokenCustomizeCheckService tokenCustomizeCheckService;
    private final AuthenticationProperties authenticateProperties;
    private final TokenGenerator tokenGenerator;
    @Nullable
    private final ApplicationEventPublisher applicationEventPublisher;
    private final RequestSignatureVerifier signatureVerifier;
    private final LocalIdGenerator localIdGenerator;

    /**
     * 兼容旧版 5 参构造器，使用默认的 {@link RequestSignatureVerifier} 与 {@link LocalIdGenerator}。
     */
    public AuthenticateTokenFilter(UserClaimService userClaimService,
            TokenCustomizeCheckService tokenCustomizeCheckService,
            AuthenticationProperties authenticateProperties,
            TokenGenerator tokenGenerator,
            @Nullable ApplicationEventPublisher applicationEventPublisher) {
        this(userClaimService, tokenCustomizeCheckService, authenticateProperties, tokenGenerator,
                applicationEventPublisher, new RequestSignatureVerifier(), LocalIdGenerator.defaultInstance());
    }

    /**
     * 全参数构造器（Spring 自动装配入口）：支持注入自定义 {@link RequestSignatureVerifier} 与 {@link LocalIdGenerator}，
     * 可选参数为 {@code null} 时自动回退默认实例。
     *
     * @param userClaimService 用户身份声明与自定义拦截服务
     * @param tokenCustomizeCheckService Token 扩展校验服务
     * @param authenticateProperties 认证配置属性
     * @param tokenGenerator Token 加解密与解析器
     * @param applicationEventPublisher 可选 Spring 事件发布器
     * @param signatureVerifier 可选请求验签器
     * @param localIdGenerator 可选本地发号器（缺失网关 traceId 时生成兜底追踪号）
     */
    @Autowired
    public AuthenticateTokenFilter(UserClaimService userClaimService,
            TokenCustomizeCheckService tokenCustomizeCheckService,
            AuthenticationProperties authenticateProperties,
            TokenGenerator tokenGenerator,
            @Nullable ApplicationEventPublisher applicationEventPublisher,
            @Nullable RequestSignatureVerifier signatureVerifier,
            @Nullable LocalIdGenerator localIdGenerator) {
        this.userClaimService = userClaimService;
        this.tokenCustomizeCheckService = tokenCustomizeCheckService;
        this.authenticateProperties = authenticateProperties;
        this.tokenGenerator = tokenGenerator;
        this.applicationEventPublisher = applicationEventPublisher;
        this.signatureVerifier = signatureVerifier != null ? signatureVerifier : new RequestSignatureVerifier();
        this.localIdGenerator = localIdGenerator != null ? localIdGenerator : LocalIdGenerator.defaultInstance();
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        String url = request.getServletPath();
        final Map<String, String> clientHeaderMap = resolveClientHeaders(request);
        final Map<String, String> customizeHeaderMap = new HashMap<>();
        if (SYSTEM_IGNORE_PATH.contains(url)) {
            return true;
        }
        // 开放接口校验，比如提供给外部的回调接口
        if (GlobalAntMatcher.match(authenticateProperties.getOpenIgnores(), url)) {
            return true;
        }
        // 必传请求头校验，放在开放接口校验之后
        final Map<String, RequestHeaderEnum> requiredClientHeaders = RequestHeaderEnum.getRequiredClientHeaders();
        for (String name : requiredClientHeaders.keySet()) {
            if (StringUtils.isBlank(request.getHeader(name))) {
                throw new BusinessException(BaseErrorCallbackCode.ILLEGAL_REQUEST);
            }
        }
        if (userClaimService == null) {
            throw new NoSuchBeanDefinitionException(UserClaimService.class);
        }

        // token 校验前置钩子：若返回失败则直接写回响应并短路
        ResponseData<Object> beforeResult = userClaimService.beforeTokenVerify(
                request, response, clientHeaderMap, customizeHeaderMap);
        if (Objects.nonNull(beforeResult) && !beforeResult.isSuccess()) {
            WebUtil.writerJson(response, JsonUtil.toJson(beforeResult));
            return false;
        }

        String clientIp = WebUtil.getHost(request);
        final String token = request.getHeader(authenticateProperties.getTokenHeaderName());
        request.setAttribute(AuthenticateConstant.CLIENT_IP, clientIp);

        UserClaim userClaim;
        if (!GlobalAntMatcher.match(authenticateProperties.getIgnores(), url)) {
            userClaim = checkAndParseAuthInfo(request, token);
            if (Objects.isNull(userClaim)) {
                throw new BusinessException(BaseErrorCallbackCode.USER_INFO_EXPIRED_OR_NOT_EXIST);
            }
        } else {
            userClaim = UserClaim.getDefaultUser();
        }

        // 添加服务端请求头
        Map<String, String> serverHeaders = resolveServerHeaders(request, userClaim, clientIp);
        clientHeaderMap.putAll(serverHeaders);

        final HashMap<String, String> allHeaderMap = new HashMap<>(clientHeaderMap);
        allHeaderMap.putAll(customizeHeaderMap);
        userClaimService.afterTokenVerifySuccess(request, userClaim, allHeaderMap, customizeHeaderMap);

        // 重放校验（统一委派 RequestSignatureVerifier）
        final long nonce = parseNonce(request.getHeader(RequestHeaderEnum.NONCE.getName()));
        final int diffMinute = Objects.requireNonNullElse(
                authenticateProperties.getTimeForceCheckDiffMinute(), DEFAULT_TIME_FORCE_CHECK_DIFF_MINUTE);
        final Duration skew = Duration.ofMinutes(diffMinute);
        signatureVerifier.verifyTimestamp(nonce, skew);

        // 校验签名
        checkSign(request);

        // 分发前钩子
        final ResponseData<Object> responseData = userClaimService.beforeDispatch(request, response, userClaim,
                allHeaderMap, customizeHeaderMap);
        if (Objects.nonNull(responseData) && !responseData.isSuccess()) {
            WebUtil.writerJson(response, JsonUtil.toJson(responseData));
            return false;
        }

        buildContext(request, userClaim, clientIp, token, serverHeaders);
        return true;
    }

    private void checkSign(HttpServletRequest request) {
        if (!authenticateProperties.isSignEnabled()) {
            return;
        }
        Map<String, Object> data = extractSignPayload(request);
        data.put(RequestHeaderEnum.NONCE.getName(), request.getHeader(RequestHeaderEnum.NONCE.getName()));
        String sign = request.getHeader(RequestHeaderEnum.SIGN.getName());
        signatureVerifier.verifySignature(data, sign, authenticateProperties.getSignSecret());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractSignPayload(HttpServletRequest request) {
        final String contentType = request.getContentType();
        boolean isJsonContentType = false;
        if (StringUtils.isNotBlank(contentType)) {
            final MediaType mediaType;
            try {
                mediaType = MediaType.parseMediaType(contentType);
            } catch (InvalidMediaTypeException e) {
                throw new BusinessException(BaseErrorCallbackCode.ILLEGAL_REQUEST);
            }
            isJsonContentType = !mediaType.isWildcardType() && !mediaType.isWildcardSubtype()
                    && (MediaType.APPLICATION_JSON.equalsTypeAndSubtype(mediaType)
                            || mediaType.getSubtype().endsWith("+json"));
        }
        if (isJsonContentType) {
            final String body = WebUtil.readBody(request);
            if (StringUtils.isBlank(body)) {
                return new HashMap<>();
            }
            try {
                Map<String, Object> payload = JsonUtil.toBean(body, Map.class);
                return payload != null ? payload : new HashMap<>();
            } catch (Exception e) {
                throw new BusinessException(BaseErrorCallbackCode.ILLEGAL_REQUEST);
            }
        }
        Map<String, Object> params = new HashMap<>();
        Map<String, String[]> parameterMap = request.getParameterMap();
        if (parameterMap != null) {
            for (Map.Entry<String, String[]> entry : parameterMap.entrySet()) {
                String[] values = entry.getValue();
                if (values != null && values.length > 0 && values[0] != null) {
                    params.put(entry.getKey(), values[0]);
                }
            }
        }
        return params;
    }

    private void buildContext(HttpServletRequest request, UserClaim userClaim, String clientIp, String token,
            Map<String, String> serverHeaders) {
        resolveRequestContext(request, userClaim, clientIp, token);
        MDC.put(AuthenticateConstant.MDC_USER_ID, UserContextUtil.getUserId());
        String traceId = StringUtils.defaultIfBlank(
                request.getHeader(RequestHeaderEnum.TRACE_ID_FROM_GATEWAY.getName()),
                serverHeaders.get(RequestHeaderEnum.TRACE_ID_FROM_GATEWAY.getName()));
        MDC.put(AuthenticateConstant.MDC_TRACE_ID, traceId);
        MDC.put(AuthenticateConstant.MDC_CLIENT_IP, UserContextUtil.getClientIpFromGateway());
        MDC.put(AuthenticateConstant.MDC_IMEI, UserContextUtil.getImei());
    }

    private String generateTraceId(String userId) {
        return String.join("-", StringUtils.defaultString(userId), localIdGenerator.nextStrId());
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
            @Nullable Exception ex) throws Exception {
        removeContext();
    }

    private UserClaim checkAndParseAuthInfo(HttpServletRequest request, String tokenHeader) {
        String tokenPrefix = authenticateProperties.getTokenPrefix();
        String token = tokenHeader;
        if (StringUtils.isNotBlank(tokenPrefix) && StringUtils.isNotBlank(tokenHeader)
                && tokenHeader.startsWith(tokenPrefix)) {
            token = tokenHeader.substring(tokenPrefix.length());
        }

        try {
            if (StringUtils.isBlank(tokenHeader)) {
                throw new UnauthorizedException(BaseErrorCallbackCode.ILLEGAL_TOKEN);
            }
            AuthenticateCheckResult authenticateCheckResult = tokenGenerator.checkToken(token);
            return tokenCustomizeCheckService.customizeCheck(request, authenticateCheckResult);
        } catch (BaseException e) {
            publishLoginFailure(token, e.getCode());
            if (e.getBaseCallbackCode() != null) {
                throw new BusinessException(e.getBaseCallbackCode());
            }
            throw e;
        } catch (Exception e) {
            publishLoginFailure(token, "SERVER_ERROR");
            throw new ServerErrorException(BaseErrorCallbackCode.SERVER_ERROR);
        }
    }

    private void publishLoginFailure(String token, String errorCode) {
        if (applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(new LoginFailureEvent(this, token, errorCode));
        }
    }

    private Map<String, String> resolveClientHeaders(HttpServletRequest request) {
        return RequestHeaderEnum.resolveClientHeaders(request);
    }

    private Map<String, String> resolveServerHeaders(HttpServletRequest request, UserClaim userClaim, String clientIp) {
        Map<String, String> serverHeaderMap = new HashMap<>();
        String userOrImei = Objects.nonNull(userClaim) ? userClaim.getUserId()
                : request.getHeader(RequestHeaderEnum.IMEI.getName());
        serverHeaderMap.put(RequestHeaderEnum.CLIENT_IP_FROM_GATEWAY.getName(), clientIp);
        serverHeaderMap.put(RequestHeaderEnum.USER_ID_FROM_GATEWAY.getName(), userOrImei);
        serverHeaderMap.put(RequestHeaderEnum.IS_GATEWAY_DISPATCH.getName(),
                RequestHeaderEnum.IS_GATEWAY_DISPATCH.getDefaultValue());
        serverHeaderMap.put(RequestHeaderEnum.TRACE_ID_FROM_GATEWAY.getName(), generateTraceId(userOrImei));
        return serverHeaderMap;
    }

    private void resolveRequestContext(HttpServletRequest request, UserClaim userClaim, String clientIp, String token) {
        UserContextUtil.setRequestContext(RequestContext.builder()
                .token(token)
                .userClaim(userClaim)
                .sign(request.getHeader(RequestHeaderEnum.SIGN.getName()))
                .os(OsEnum.resolve(request.getHeader(RequestHeaderEnum.OS.getName())))
                .imei(request.getHeader(RequestHeaderEnum.IMEI.getName()))
                .nonce(parseNonce(request.getHeader(RequestHeaderEnum.NONCE.getName())))
                .versionCode(parseVersionCode(request.getHeader(RequestHeaderEnum.VERSION_CODE.getName())))
                .version(request.getHeader(RequestHeaderEnum.VERSION.getName()))
                .language(request.getHeader(RequestHeaderEnum.LANGUAGE.getName()))
                .timeZone(request.getHeader(RequestHeaderEnum.TIME_ZONE.getName()))
                .osVersion(request.getHeader(RequestHeaderEnum.OS_VERSION.getName()))
                .deviceMode(request.getHeader(RequestHeaderEnum.DEVICE_MODE.getName()))
                .requestUri(request.getRequestURI())
                .clientIp(clientIp)
                .clientIpFromGateway(clientIp)
                .userIdFromGateway(userClaim.getUserId())
                .build());
    }

    private void removeContext() {
        UserContextUtil.removeRequestContext();
        UserContextUtil.removeUserClaim();
        MDC.remove(AuthenticateConstant.MDC_USER_ID);
        MDC.remove(AuthenticateConstant.MDC_TRACE_ID);
        MDC.remove(AuthenticateConstant.MDC_CLIENT_IP);
        MDC.remove(AuthenticateConstant.MDC_IMEI);
    }

    private static long parseNonce(String nonceValue) {
        try {
            return Long.parseLong(StringUtils.defaultIfBlank(nonceValue, "0"));
        } catch (NumberFormatException e) {
            throw new BusinessException(BaseErrorCallbackCode.ILLEGAL_REQUEST);
        }
    }

    private static int parseVersionCode(String versionCode) {
        try {
            return Integer.parseInt(StringUtils.defaultIfBlank(versionCode, "0"));
        } catch (NumberFormatException e) {
            throw new BusinessException(BaseErrorCallbackCode.ILLEGAL_REQUEST);
        }
    }
}
