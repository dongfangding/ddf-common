package com.ddf.boot.common.mvc.requestsign;

import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.common.request.BaseSign;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.RequestSignatureVerifier;
import com.ddf.boot.common.core.util.SignatureUtil;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link RequestSignAspect} 独立验签切面测试（脱离 {@code @Log} 独立生效，基于固定时钟确定性校验）。
 */
class RequestSignAspectTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String SECRET = "abcdefghijklmnopqrstuvwxyz123456";
    private final RequestSignatureVerifier fixedVerifier =
            new RequestSignatureVerifier(Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));

    @Test
    @DisplayName("无 RequestSign 注解时应直接放行")
    void shouldPassWhenNoRequestSignAnnotation() throws Exception {
        RequestSignAspect aspect = newAspect();
        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("plain", SignedPayload.class),
                new String[] {"payload"}, new SignedPayload(null, null, "demo"));

        assertThatCode(() -> aspect.verify(jp)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("缺少签名时应抛出 SIGN_ERROR")
    void shouldThrowWhenSignIsMissing() throws Exception {
        RequestSignAspect aspect = newAspect();
        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signed", SignedPayload.class),
                new String[] {"payload"}, new SignedPayload(null, null, "demo"));

        assertThatThrownBy(() -> aspect.verify(jp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    @DisplayName("开启 nonce 且时间戳过期时应抛出 SIGN_TIMESTAMP_ERROR")
    void shouldThrowWhenNonceTimestampExpired() throws Exception {
        RequestSignAspect aspect = newAspect();
        SignedPayload payload = new SignedPayload("fake-sign", NOW - 10_000L, "demo");
        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedWithNonce", SignedPayload.class),
                new String[] {"payload"}, payload);

        assertThatThrownBy(() -> aspect.verify(jp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
    }

    @Test
    @DisplayName("方法级与类级 @RequestSign 在合法签名下均应通过")
    void shouldPassForMethodAndClassLevelRequestSign() throws Exception {
        RequestSignAspect aspect = newAspect();
        SignedPayload payload = new SignedPayload(null, NOW, "demo");
        payload.setSign(SignatureUtil.genSelfSignature(SECRET, payload));

        JoinPoint methodJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedWithNonce", SignedPayload.class),
                new String[] {"payload"}, payload);
        assertThatCode(() -> aspect.verify(methodJp)).doesNotThrowAnyException();

        JoinPoint classJp = buildJoinPoint(ClassSignedController.class,
                ClassSignedController.class.getDeclaredMethod("submit", SignedPayload.class),
                new String[] {"payload"}, payload);
        assertThatCode(() -> aspect.verify(classJp)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("普通参数签名合法时也应通过")
    void shouldPassWhenPlainArgumentsSignatureIsValid() throws Exception {
        RequestSignAspect aspect = newAspect();
        Map<String, Object> signSource = new LinkedHashMap<>();
        signSource.put("name", "codex");
        String sign = SignatureUtil.genSelfSignature(SECRET, signSource);

        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedPlain", String.class, String.class),
                new String[] {"sign", "name"}, sign, "codex");
        assertThatCode(() -> aspect.verify(jp)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("JDK 动态代理场景下应解析实现类方法级与类级 @RequestSign 注解防止绕过")
    void shouldResolveRequestSignOnTargetImplementationBehindJdkProxy() throws Exception {
        RequestSignAspect aspect = newAspect();
        Method ifaceMethod = ProxyEndpoint.class.getDeclaredMethod("handle", SignedPayload.class);

        // 实现类方法级 @RequestSign：缺签必须拦截
        JoinPoint methodAnnotatedJp = buildJoinPointWithTarget(new MethodAnnotatedEndpointImpl(),
                ProxyEndpoint.class, ifaceMethod, new String[] {"payload"},
                new SignedPayload(null, null, "demo"));
        assertThatThrownBy(() -> aspect.verify(methodAnnotatedJp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        // 实现类类级 @RequestSign：缺签必须拦截，合法签名通过
        JoinPoint classAnnotatedFailJp = buildJoinPointWithTarget(new ClassAnnotatedEndpointImpl(),
                ProxyEndpoint.class, ifaceMethod, new String[] {"payload"},
                new SignedPayload(null, null, "demo"));
        assertThatThrownBy(() -> aspect.verify(classAnnotatedFailJp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        SignedPayload validPayload = new SignedPayload(null, NOW, "demo");
        validPayload.setSign(SignatureUtil.genSelfSignature(SECRET, validPayload));
        JoinPoint classAnnotatedPassJp = buildJoinPointWithTarget(new ClassAnnotatedEndpointImpl(),
                ProxyEndpoint.class, ifaceMethod, new String[] {"payload"}, validPayload);
        assertThatCode(() -> aspect.verify(classAnnotatedPassJp)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("RequestSignAspect 应声明高优先级 @Order(Ordered.HIGHEST_PRECEDENCE + 10)")
    void shouldDeclareHighPrecedenceOrderAnnotation() {
        Order order = RequestSignAspect.class.getAnnotation(Order.class);
        assertThat(order).isNotNull();
        assertThat(order.value()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 10);
    }

    @Test
    @DisplayName("无参数名（未开启 -parameters）时，BaseSign 参数仍可直接验签（合法放行、缺签拦截）")
    void shouldVerifyBaseSignDirectlyEvenWhenParameterNamesAreNull() throws Exception {
        RequestSignAspect aspect = newAspect();
        SignedPayload validPayload = new SignedPayload(null, NOW, "demo");
        validPayload.setSign(SignatureUtil.genSelfSignature(SECRET, validPayload));

        JoinPoint validJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedWithNonce", SignedPayload.class),
                null, validPayload);
        assertThatCode(() -> aspect.verify(validJp)).doesNotThrowAnyException();

        JoinPoint invalidJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signed", SignedPayload.class),
                null, new SignedPayload(null, null, "demo"));
        assertThatThrownBy(() -> aspect.verify(invalidJp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    @DisplayName("普通参数方法缺失参数名（未开启 -parameters）时必须 fail-closed 抛出 SIGN_ERROR")
    void shouldFailClosedWhenMethodHasArgsButParameterNamesAreNull() throws Exception {
        RequestSignAspect aspect = newAspect();
        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedPlain", String.class, String.class),
                null, "some-sign", "codex");

        assertThatThrownBy(() -> aspect.verify(jp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    @DisplayName("生效的 @RequestSign 无参方法应 fail-closed 抛出 SIGN_ERROR")
    void shouldFailClosedWhenNoArgMethodHasActiveRequestSign() throws Exception {
        RequestSignAspect aspect = newAspect();
        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedNoArg"),
                null);

        assertThatThrownBy(() -> aspect.verify(jp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    @DisplayName("入参全部为不可序列化对象（如 HttpServletRequest）时应 fail-closed 抛出 SIGN_ERROR")
    void shouldFailClosedWhenOnlyNonSerializableArgsPresent() throws Exception {
        RequestSignAspect aspect = newAspect();
        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedOnlyRequest", HttpServletRequest.class),
                new String[] {"request"}, new MockHttpServletRequest());

        assertThatThrownBy(() -> aspect.verify(jp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    @DisplayName("@RequestSign(ignore = true) 应跳过验签（包括类级 @RequestSign 控制器内的豁免方法）")
    void shouldSkipVerificationWhenRequestSignIgnoreIsTrue() throws Exception {
        RequestSignAspect aspect = newAspect();
        JoinPoint methodIgnoreJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("ignoredNoArg"),
                null);
        assertThatCode(() -> aspect.verify(methodIgnoreJp)).doesNotThrowAnyException();

        JoinPoint classMethodIgnoreJp = buildJoinPoint(ClassSignedController.class,
                ClassSignedController.class.getDeclaredMethod("health"),
                null);
        assertThatCode(() -> aspect.verify(classMethodIgnoreJp)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("非 BaseSign POJO 参数应经 JSON 归一化后参与平铺验签，篡改字段必须拦截")
    void shouldFlattenAndVerifyNonBaseSignPojoArgument() throws Exception {
        RequestSignAspect aspect = newAspect();
        OrderDto order = new OrderDto(1001L, "book");
        Map<String, Object> signSource = new LinkedHashMap<>();
        signSource.put("order", Map.of("orderId", 1001L, "item", "book"));
        String sign = SignatureUtil.genSelfSignature(SECRET, signSource, true);

        JoinPoint validJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedWithPojo", String.class, OrderDto.class),
                new String[] {"sign", "order"}, sign, order);
        assertThatCode(() -> aspect.verify(validJp)).doesNotThrowAnyException();

        // 篡改 POJO 内部字段，旧实现会因 collectParams 跳过非 Map POJO 而误放行，新实现必须拦截
        OrderDto tampered = new OrderDto(1001L, "luxury-watch");
        JoinPoint tamperedJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedWithPojo", String.class, OrderDto.class),
                new String[] {"sign", "order"}, sign, tampered);
        assertThatThrownBy(() -> aspect.verify(tamperedJp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    @DisplayName("BaseSign 与额外可序列化参数共存时应合并验签，篡改额外参数必须拦截")
    void shouldMergeExtraSerializableArgsWithBaseSignAndRejectTampering() throws Exception {
        RequestSignAspect aspect = newAspect();
        Map<String, Object> signSource = new LinkedHashMap<>();
        signSource.put("orderId", 42L);
        signSource.put("name", "demo");
        signSource.put(BaseSign.SELF_TIMESTAMP_FIELD, NOW);
        String sign = SignatureUtil.genSelfSignature(SECRET, signSource, true);
        SignedPayload payload = new SignedPayload(sign, NOW, "demo");

        JoinPoint validJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedBaseSignWithOrderId", Long.class, SignedPayload.class),
                new String[] {"orderId", "payload"}, 42L, payload);
        assertThatCode(() -> aspect.verify(validJp)).doesNotThrowAnyException();

        // 篡改 PathVariable orderId 必须验签失败
        JoinPoint tamperedJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedBaseSignWithOrderId", Long.class, SignedPayload.class),
                new String[] {"orderId", "payload"}, 99L, payload);
        assertThatThrownBy(() -> aspect.verify(tamperedJp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        // 存在额外可序列化参数但缺失参数名时必须 fail-closed
        JoinPoint missingNamesJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedBaseSignWithOrderId", Long.class, SignedPayload.class),
                null, 42L, payload);
        assertThatThrownBy(() -> aspect.verify(missingNamesJp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        // 仅有 BaseSign + HttpServletRequest 时不视为额外可序列化参数，无参数名仍可直接验签
        SignedPayload onlyBasePayload = new SignedPayload(null, NOW, "demo");
        onlyBasePayload.setSign(SignatureUtil.genSelfSignature(SECRET, onlyBasePayload));
        JoinPoint withRequestJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedBaseSignWithRequest", SignedPayload.class,
                        HttpServletRequest.class),
                null, onlyBasePayload, new MockHttpServletRequest());
        assertThatCode(() -> aspect.verify(withRequestJp)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("普通参数开启 nonce 时应先校验时间戳再校验签名，且拒绝浮点数/BigDecimal 小数时间戳")
    void shouldCheckTimestampBeforeSignAndRejectFloatingPointTimestamps() throws Exception {
        RequestSignAspect aspect = newAspect();
        // 缺少 sign 且缺少/过期 nonceTimestamp：应统一先报 SIGN_TIMESTAMP_ERROR（与 BaseSign 路径一致）
        JoinPoint missingBothJp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedPlainWithObjectTs", String.class, Object.class),
                new String[] {"name", BaseSign.SELF_TIMESTAMP_FIELD}, "codex", NOW - 60_000L);
        assertThatThrownBy(() -> aspect.verify(missingBothJp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());

        // Double / Float / BigDecimal 小数不能直接按 Number.longValue() 截断，应抛 SIGN_TIMESTAMP_ERROR
        for (Object invalidTs : new Object[] {Double.valueOf(NOW + 0.5), Float.valueOf(1000.5f),
                new BigDecimal(NOW + ".5")}) {
            JoinPoint floatTsJp = buildJoinPoint(DemoController.class,
                    DemoController.class.getDeclaredMethod("signedPlainWithObjectTs", String.class, Object.class),
                    new String[] {"name", BaseSign.SELF_TIMESTAMP_FIELD}, "codex", invalidTs);
            assertThatThrownBy(() -> aspect.verify(floatTsJp))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
        }
    }

    @Test
    @DisplayName("BaseSign 缺少 nonceTimestamp 时禁止回退读取 paramMap 中的外部时间戳")
    void shouldNotFallbackToParamMapTimestampWhenBaseSignTimestampIsNull() throws Exception {
        RequestSignAspect aspect = newAspect();
        SignedPayload payload = new SignedPayload(null, null, "demo");
        payload.setSign(SignatureUtil.genSelfSignature(SECRET, payload));

        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedBaseSignWithExtraTs", SignedPayload.class, Long.class),
                new String[] {"payload", BaseSign.SELF_TIMESTAMP_FIELD}, payload, NOW);

        assertThatThrownBy(() -> aspect.verify(jp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
    }

    @Test
    @DisplayName("普通参数携带字符串形式时间戳且签名合法时应通过")
    void shouldPassPlainArgsWithStringNonceTimestamp() throws Exception {
        RequestSignAspect aspect = newAspect();
        Map<String, Object> signSource = new LinkedHashMap<>();
        signSource.put("name", "codex");
        signSource.put(BaseSign.SELF_TIMESTAMP_FIELD, String.valueOf(NOW));
        String sign = SignatureUtil.genSelfSignature(SECRET, signSource);

        JoinPoint jp = buildJoinPoint(DemoController.class,
                DemoController.class.getDeclaredMethod("signedPlainWithNonce", String.class, String.class, String.class),
                new String[] {"sign", "name", BaseSign.SELF_TIMESTAMP_FIELD}, sign, "codex", String.valueOf(NOW));

        assertThatCode(() -> aspect.verify(jp)).doesNotThrowAnyException();
    }

    private RequestSignAspect newAspect() {
        GlobalProperties props = new GlobalProperties();
        props.setSignSecret(SECRET);
        return new RequestSignAspect(props, fixedVerifier);
    }

    private static JoinPoint buildJoinPoint(Class<?> targetClass, Method method, String[] paramNames, Object... args) {
        return buildJoinPointWithTarget(null, targetClass, method, paramNames, args);
    }

    private static JoinPoint buildJoinPointWithTarget(Object target, Class<?> declaringClass, Method method,
            String[] paramNames, Object... args) {
        JoinPoint jp = mock(JoinPoint.class);
        MethodSignature sig = mock(MethodSignature.class);
        when(jp.getTarget()).thenReturn(target);
        when(jp.getSignature()).thenReturn(sig);
        when(jp.getArgs()).thenReturn(args);
        when(sig.getMethod()).thenReturn(method);
        when(sig.getDeclaringType()).thenReturn(declaringClass);
        when(sig.getParameterNames()).thenReturn(paramNames);
        return jp;
    }

    interface ProxyEndpoint {
        void handle(SignedPayload payload);
    }

    static class MethodAnnotatedEndpointImpl implements ProxyEndpoint {
        @Override
        @RequestSign
        public void handle(SignedPayload payload) {
        }
    }

    @RequestSign
    static class ClassAnnotatedEndpointImpl implements ProxyEndpoint {
        @Override
        public void handle(SignedPayload payload) {
        }
    }

    static class DemoController {
        public void plain(SignedPayload payload) {
        }

        @RequestSign
        public void signed(SignedPayload payload) {
        }

        @RequestSign
        public void signedNoArg() {
        }

        @RequestSign(ignore = true)
        public void ignoredNoArg() {
        }

        @RequestSign
        public void signedOnlyRequest(HttpServletRequest request) {
        }

        @RequestSign
        public void signedWithPojo(String sign, OrderDto order) {
        }

        @RequestSign(nonce = true, nonceIntervalSeconds = 5)
        public void signedBaseSignWithOrderId(Long orderId, SignedPayload payload) {
        }

        @RequestSign(nonce = true, nonceIntervalSeconds = 5)
        public void signedBaseSignWithRequest(SignedPayload payload, HttpServletRequest request) {
        }

        @RequestSign(nonce = true, nonceIntervalSeconds = 5)
        public void signedPlainWithObjectTs(String name, Object nonceTimestamp) {
        }

        @RequestSign(nonce = true, nonceIntervalSeconds = 1)
        public void signedWithNonce(SignedPayload payload) {
        }

        @RequestSign(nonce = true, nonceIntervalSeconds = 1)
        public void signedBaseSignWithExtraTs(SignedPayload payload, Long nonceTimestamp) {
        }

        @RequestSign
        public void signedPlain(String sign, String name) {
        }

        @RequestSign(nonce = true, nonceIntervalSeconds = 5)
        public void signedPlainWithNonce(String sign, String name, String nonceTimestamp) {
        }
    }

    @RequestSign
    static class ClassSignedController {
        public void submit(SignedPayload payload) {
        }

        @RequestSign(ignore = true)
        public void health() {
        }
    }

    static class OrderDto {
        private Long orderId;
        private String item;

        OrderDto(Long orderId, String item) {
            this.orderId = orderId;
            this.item = item;
        }

        public Long getOrderId() {
            return orderId;
        }

        public void setOrderId(Long orderId) {
            this.orderId = orderId;
        }

        public String getItem() {
            return item;
        }

        public void setItem(String item) {
            this.item = item;
        }
    }

    static class SignedPayload implements BaseSign {
        private String sign;
        private Long nonceTimestamp;
        private String name;

        SignedPayload(String sign, Long nonceTimestamp, String name) {
            this.sign = sign;
            this.nonceTimestamp = nonceTimestamp;
            this.name = name;
        }

        @Override
        public String getSign() {
            return sign;
        }

        public void setSign(String sign) {
            this.sign = sign;
        }

        @Override
        public Long getNonceTimestamp() {
            return nonceTimestamp;
        }

        public void setNonceTimestamp(Long nonceTimestamp) {
            this.nonceTimestamp = nonceTimestamp;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
