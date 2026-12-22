package com.ddf.boot.common.authentication.filter;

import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.authentication.UserClaim;
import com.ddf.boot.common.api.model.common.request.RequestHeaderEnum;
import com.ddf.boot.common.api.model.common.response.ResponseData;
import com.ddf.boot.common.api.util.UserContextUtil;
import com.ddf.boot.common.authentication.config.AuthenticationProperties;
import com.ddf.boot.common.authentication.consts.AuthenticateConstant;
import com.ddf.boot.common.authentication.interfaces.TokenCustomizeCheckService;
import com.ddf.boot.common.authentication.interfaces.UserClaimService;
import com.ddf.boot.common.core.authentication.DefaultTokenGenerator;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.GlobalCrypto;
import com.ddf.boot.common.core.crypto.RequestSignatureVerifier;
import com.ddf.boot.common.core.event.LoginFailureEvent;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import com.ddf.boot.common.core.util.SignatureUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.util.ContentCachingRequestWrapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AuthenticateTokenFilter} 纯内存端到端行为测试（基于 Mock Servlet + 固定时钟，零 Spring 容器）。
 */
class AuthenticateTokenFilterTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String AES_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String SIGN_SECRET = "abcdefghijklmnopqrstuvwxyz123456";

    @AfterEach
    void cleanupThreadLocals() {
        UserContextUtil.removeRequestContext();
        UserContextUtil.removeUserClaim();
        MDC.clear();
    }

    @Test
    void shouldBypassSystemAndOpenIgnorePaths() throws Exception {
        AuthenticationProperties props = baseProperties();
        props.setOpenIgnores(List.of("/open/**"));
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        MockHttpServletRequest errorReq = new MockHttpServletRequest("GET", "/error");
        errorReq.setServletPath("/error");
        assertThat(filter.preHandle(errorReq, new MockHttpServletResponse(), new Object())).isTrue();

        MockHttpServletRequest openReq = new MockHttpServletRequest("POST", "/open/callback");
        openReq.setServletPath("/open/callback");
        assertThat(filter.preHandle(openReq, new MockHttpServletResponse(), new Object())).isTrue();
    }

    @Test
    void shouldShortCircuitWhenBeforeTokenVerifyFails() throws Exception {
        UserClaimService blockingService = new UserClaimService() {
            @Override
            public ResponseData<Object> beforeTokenVerify(HttpServletRequest request, HttpServletResponse response,
                    Map<String, String> clientHeaderMap, Map<String, String> customizeHeaderMap) {
                return ResponseData.failure("BLOCKED", "maintenance mode");
            }

            @Override
            public UserClaim getStoreUserInfo(HttpServletRequest request, UserClaim userClaim) {
                return userClaim;
            }
        };
        AuthenticateTokenFilter filter = createFilter(baseProperties(), blockingService, new ArrayList<>());
        MockHttpServletRequest request = buildSignedRequest("/api/orders", null, NOW, Map.of("id", "1"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean passed = filter.preHandle(request, response, new Object());

        assertThat(passed).isFalse();
        assertThat(response.getContentAsString()).contains("BLOCKED", "maintenance mode");
    }

    @Test
    void shouldAuthenticateVerifyQuerySignPopulateContextAndCleanup() throws Exception {
        AuthenticationProperties props = baseProperties();
        props.setTokenPrefix("Bearer ");
        DefaultTokenGenerator tokenGenerator = newTokenGenerator();
        String rawToken = tokenGenerator.createToken(UserClaim.mockUser("u-100")).getToken();

        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), tokenGenerator, new ArrayList<>());
        MockHttpServletRequest request = buildSignedRequest("/api/orders", "Bearer " + rawToken, NOW,
                Map.of("orderId", "ord-9"));
        request.setRemoteAddr("10.1.2.3");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean passed = filter.preHandle(request, response, new Object());

        assertThat(passed).isTrue();
        assertThat(request.getAttribute(AuthenticateConstant.CLIENT_IP)).isEqualTo("10.1.2.3");
        assertThat(UserContextUtil.getUserId()).isEqualTo("u-100");
        assertThat(UserContextUtil.getClientIpFromGateway()).isEqualTo("10.1.2.3");
        assertThat(MDC.get(AuthenticateConstant.MDC_USER_ID)).isEqualTo("u-100");
        assertThat(MDC.get(AuthenticateConstant.MDC_TRACE_ID)).startsWith("u-100-");

        filter.afterCompletion(request, response, new Object(), null);
        assertThat(UserContextUtil.getUserId()).isNull();
        assertThat(UserContextUtil.getRequestContext().getToken()).isNull();
        assertThat(MDC.get(AuthenticateConstant.MDC_USER_ID)).isNull();
    }

    @Test
    void shouldRejectExpiredNonceAndInvalidSignatureAndPublishLoginFailureOnBadToken() {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        List<Object> events = new ArrayList<>();
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), events);

        // 过期时间戳
        MockHttpServletRequest expiredReq = buildSignedRequest("/public/ping", null, NOW - 15 * 60_000L, Map.of());
        assertThatThrownBy(() -> filter.preHandle(expiredReq, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());

        // 篡改签名
        MockHttpServletRequest badSignReq = buildSignedRequest("/public/ping", null, NOW, Map.of("k", "v"));
        badSignReq.removeHeader(RequestHeaderEnum.SIGN.getName());
        badSignReq.addHeader(RequestHeaderEnum.SIGN.getName(), "tampered-sign");
        assertThatThrownBy(() -> filter.preHandle(badSignReq, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        // 缺失 token 触发 LoginFailureEvent
        MockHttpServletRequest noTokenReq = buildSignedRequest("/api/private", null, NOW, Map.of());
        assertThatThrownBy(() -> filter.preHandle(noTokenReq, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class);
        assertThat(events).hasSize(1);
        assertThat(events.get(0)).isInstanceOf(LoginFailureEvent.class);
    }

    @Test
    void shouldVerifyFormUrlEncodedPayloadFromParameterMapInsteadOfJsonBody() throws Exception {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        MockHttpServletRequest request = buildSignedRequest("POST", "/public/form", null, NOW,
                Map.of("foo", "bar", "num", "42"));
        request.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE + ";charset=UTF-8");
        request.setContent("foo=bar&num=42".getBytes(StandardCharsets.UTF_8));
        ContentCachingRequestWrapper wrapper = new ContentCachingRequestWrapper(request);
        wrapper.getInputStream().readAllBytes();

        boolean passed = filter.preHandle(wrapper, new MockHttpServletResponse(), new Object());
        assertThat(passed).isTrue();
    }

    @Test
    void shouldFallbackToEmptyMapWhenJsonBodyIsNullLiteral() throws Exception {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        MockHttpServletRequest request = buildSignedRequest("POST", "/public/json-null", null, NOW, Map.of());
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent("null".getBytes(StandardCharsets.UTF_8));
        ContentCachingRequestWrapper wrapper = new ContentCachingRequestWrapper(request);
        wrapper.getInputStream().readAllBytes();

        boolean passed = filter.preHandle(wrapper, new MockHttpServletResponse(), new Object());
        assertThat(passed).isTrue();
    }

    @Test
    void shouldThrowIllegalRequestWhenContentTypeIsInvalid() {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        MockHttpServletRequest request = buildSignedRequest("POST", "/public/bad-ct", null, NOW, Map.of());
        request.setContentType("not-a-valid-media-type");

        assertThatThrownBy(() -> filter.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.ILLEGAL_REQUEST.getCode());
    }

    @Test
    void shouldIgnoreNullOrEmptyParameterArraysDuringSignExtraction() throws Exception {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        MockHttpServletRequest baseReq = buildSignedRequest("GET", "/public/empty-params", null, NOW,
                Map.of("validKey", "validVal"));
        Map<String, String[]> customParams = new HashMap<>();
        customParams.put("validKey", new String[] {"validVal"});
        customParams.put("emptyArr", new String[0]);
        customParams.put("nullArr", null);
        customParams.put("nullFirst", new String[] {null});

        HttpServletRequest wrapped = new HttpServletRequestWrapper(baseReq) {
            @Override
            public Map<String, String[]> getParameterMap() {
                return customParams;
            }
        };

        boolean passed = filter.preHandle(wrapped, new MockHttpServletResponse(), new Object());
        assertThat(passed).isTrue();
    }

    @Test
    void shouldNotThrowNpeWhenBaseExceptionHasNullCallbackCode() {
        AuthenticationProperties props = baseProperties();
        DefaultTokenGenerator tokenGenerator = newTokenGenerator();
        String rawToken = tokenGenerator.createToken(UserClaim.mockUser("u-200")).getToken();
        List<Object> events = new ArrayList<>();
        TokenCustomizeCheckService failingCheckService = (request, result) -> {
            throw new BusinessException("CUSTOM_AUTH_DENIED", "account locked");
        };
        RequestSignatureVerifier verifier = new RequestSignatureVerifier(
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
        AuthenticateTokenFilter filter = new AuthenticateTokenFilter(defaultUserClaimService(), failingCheckService,
                props, tokenGenerator, events::add, verifier, new LocalIdGenerator(1L, 1L));

        MockHttpServletRequest request = buildSignedRequest("/api/orders", rawToken, NOW, Map.of());

        assertThatThrownBy(() -> filter.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("CUSTOM_AUTH_DENIED");
        assertThat(events).hasSize(1);
        LoginFailureEvent event = (LoginFailureEvent) events.get(0);
        assertThat(event.getErrorCode()).isEqualTo("CUSTOM_AUTH_DENIED");
    }

    @Test
    void shouldSupportLegacyFiveArgConstructorAndNullableDependencies() throws Exception {
        AuthenticationProperties props = baseProperties();
        DefaultTokenGenerator tokenGenerator = newTokenGenerator();
        String rawToken = tokenGenerator.createToken(UserClaim.mockUser("u-legacy")).getToken();
        TokenCustomizeCheckService checkService = (request, result) -> result.getUserClaim();

        AuthenticateTokenFilter legacyFilter = new AuthenticateTokenFilter(
                defaultUserClaimService(), checkService, props, tokenGenerator, null);

        long nowMillis = System.currentTimeMillis();
        MockHttpServletRequest request = buildSignedRequest("/api/legacy", rawToken, nowMillis, Map.of("k", "v"));
        assertThat(legacyFilter.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(MDC.get(AuthenticateConstant.MDC_TRACE_ID)).startsWith("u-legacy-");

        legacyFilter.afterCompletion(request, new MockHttpServletResponse(), new Object(), null);

        // 7 参构造器中 signatureVerifier 与 localIdGenerator 传 null 时也应安全兜底默认实例
        AuthenticateTokenFilter fallbackFilter = new AuthenticateTokenFilter(
                defaultUserClaimService(), checkService, props, tokenGenerator, null, null, null);
        MockHttpServletRequest request2 = buildSignedRequest("/api/fallback", rawToken, nowMillis, Map.of("k", "v"));
        assertThat(fallbackFilter.preHandle(request2, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(MDC.get(AuthenticateConstant.MDC_TRACE_ID)).startsWith("u-legacy-");
    }

    @Test
    void shouldDefaultTimeForceCheckDiffMinuteToTenWhenNull() throws Exception {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        props.setTimeForceCheckDiffMinute(null);
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        // 9 分钟前仍在默认 10 分钟窗口内，不应抛 NPE 且应放行
        MockHttpServletRequest validReq = buildSignedRequest("/public/ping", null, NOW - 9 * 60_000L, Map.of());
        assertThat(filter.preHandle(validReq, new MockHttpServletResponse(), new Object())).isTrue();

        // 11 分钟前超出默认 10 分钟窗口，应拒绝
        MockHttpServletRequest expiredReq = buildSignedRequest("/public/ping", null, NOW - 11 * 60_000L, Map.of());
        assertThatThrownBy(() -> filter.preHandle(expiredReq, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
    }

    @Test
    void shouldNotBypassQueryParamSignWithWildcardContentType() {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        // 仅按空参数签名，再携带被篡改的 query 参数与通配 Content-Type: */*，绝不能绕过 parameterMap 验签
        MockHttpServletRequest wildcardReq = buildSignedRequest("GET", "/public/query", null, NOW, Map.of());
        wildcardReq.addParameter("amount", "999999");
        wildcardReq.setContentType(MediaType.ALL_VALUE);

        assertThatThrownBy(() -> filter.preHandle(wildcardReq, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        // application/* 同样不得走 JSON 分支绕过
        MockHttpServletRequest subWildcardReq = buildSignedRequest("GET", "/public/query", null, NOW, Map.of());
        subWildcardReq.addParameter("amount", "999999");
        subWildcardReq.setContentType("application/*");

        assertThatThrownBy(() -> filter.preHandle(subWildcardReq, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    void shouldRejectMalformedOrArrayJsonBodyAsIllegalRequestAndSupportPlusJsonAndSignDisabled() throws Exception {
        AuthenticationProperties props = baseProperties();
        props.setIgnores(List.of("/public/**"));
        AuthenticateTokenFilter filter = createFilter(props, defaultUserClaimService(), new ArrayList<>());

        MockHttpServletRequest arrayReq = buildSignedRequest("POST", "/public/json", null, NOW, Map.of());
        arrayReq.setContentType(MediaType.APPLICATION_JSON_VALUE);
        arrayReq.setContent("[1,2,3]".getBytes(StandardCharsets.UTF_8));
        ContentCachingRequestWrapper arrayWrapper = new ContentCachingRequestWrapper(arrayReq);
        arrayWrapper.getInputStream().readAllBytes();
        assertThatThrownBy(() -> filter.preHandle(arrayWrapper, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.ILLEGAL_REQUEST.getCode());

        MockHttpServletRequest badJsonReq = buildSignedRequest("POST", "/public/json", null, NOW, Map.of());
        badJsonReq.setContentType("application/problem+json");
        badJsonReq.setContent("{bad".getBytes(StandardCharsets.UTF_8));
        ContentCachingRequestWrapper badWrapper = new ContentCachingRequestWrapper(badJsonReq);
        badWrapper.getInputStream().readAllBytes();
        assertThatThrownBy(() -> filter.preHandle(badWrapper, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.ILLEGAL_REQUEST.getCode());

        // signEnabled=false 跳过验签与 body 解析（保留必传客户端头，但即使篡改 SIGN 与传入非法 JSON 也放行）
        props.setSignEnabled(false);
        AuthenticateTokenFilter noSignFilter = createFilter(props, defaultUserClaimService(), new ArrayList<>());
        MockHttpServletRequest noSignReq = buildSignedRequest("POST", "/public/json", null, NOW, Map.of());
        noSignReq.removeHeader(RequestHeaderEnum.SIGN.getName());
        noSignReq.addHeader(RequestHeaderEnum.SIGN.getName(), "invalid-sign");
        noSignReq.setContentType(MediaType.APPLICATION_JSON_VALUE);
        noSignReq.setContent("{bad".getBytes(StandardCharsets.UTF_8));
        assertThat(noSignFilter.preHandle(noSignReq, new MockHttpServletResponse(), new Object())).isTrue();
    }

    private AuthenticationProperties baseProperties() {
        AuthenticationProperties props = new AuthenticationProperties();
        props.setSignEnabled(true);
        props.setSignSecret(SIGN_SECRET);
        props.setTimeForceCheckDiffMinute(10);
        return props;
    }

    private DefaultTokenGenerator newTokenGenerator() {
        GlobalProperties gp = new GlobalProperties();
        gp.setAesSecret(AES_SECRET);
        return new DefaultTokenGenerator(new GlobalCrypto(gp), null, null);
    }

    private UserClaimService defaultUserClaimService() {
        return (request, userClaim) -> userClaim;
    }

    private AuthenticateTokenFilter createFilter(AuthenticationProperties props, UserClaimService userClaimService,
            List<Object> events) {
        return createFilter(props, userClaimService, newTokenGenerator(), events);
    }

    private AuthenticateTokenFilter createFilter(AuthenticationProperties props, UserClaimService userClaimService,
            DefaultTokenGenerator tokenGenerator, List<Object> events) {
        TokenCustomizeCheckService checkService = (request, result) -> result.getUserClaim();
        RequestSignatureVerifier verifier = new RequestSignatureVerifier(
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
        return new AuthenticateTokenFilter(userClaimService, checkService, props, tokenGenerator,
                events::add, verifier, new LocalIdGenerator(1L, 1L));
    }

    private MockHttpServletRequest buildSignedRequest(String path, String tokenHeader, long nonce,
            Map<String, String> queryParams) {
        return buildSignedRequest("GET", path, tokenHeader, nonce, queryParams);
    }

    private MockHttpServletRequest buildSignedRequest(String method, String path, String tokenHeader, long nonce,
            Map<String, String> queryParams) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        // 填充全部必传客户端头（SIGN 由下方按实际参数计算后写入）
        for (String required : RequestHeaderEnum.getRequiredClientHeaders().keySet()) {
            if (RequestHeaderEnum.SIGN.getName().equals(required)) {
                continue;
            }
            if (RequestHeaderEnum.NONCE.getName().equals(required)) {
                request.addHeader(required, String.valueOf(nonce));
            } else if (RequestHeaderEnum.VERSION_CODE.getName().equals(required)) {
                request.addHeader(required, "100");
            } else if (RequestHeaderEnum.OS.getName().equals(required)) {
                request.addHeader(required, "ANDROID");
            } else {
                request.addHeader(required, "v-" + required);
            }
        }
        if (request.getHeader(RequestHeaderEnum.NONCE.getName()) == null) {
            request.addHeader(RequestHeaderEnum.NONCE.getName(), String.valueOf(nonce));
        }
        if (tokenHeader != null) {
            request.addHeader("ACCESS-TOKEN", tokenHeader);
        }
        Map<String, Object> signPayload = new LinkedHashMap<>();
        queryParams.forEach((k, v) -> {
            request.addParameter(k, v);
            signPayload.put(k, v);
        });
        signPayload.put(RequestHeaderEnum.NONCE.getName(), String.valueOf(nonce));
        String sign = SignatureUtil.genSelfSignature(SIGN_SECRET, signPayload);
        request.addHeader(RequestHeaderEnum.SIGN.getName(), sign);
        return request;
    }
}
