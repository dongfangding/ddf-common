package com.ddf.boot.common.mvc.requestsign;

import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.common.request.BaseSign;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.RequestSignatureVerifier;
import com.ddf.boot.common.mvc.util.AopUtil;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.Order;
import org.springframework.web.multipart.MultipartFile;

/**
 * 独立的 {@link RequestSign} 请求验签切面：直接匹配 {@code @RequestSign} 注解（不再寄生于 {@code @Log} 切面），
 * 并将时间戳防重放与平铺签名校验统一委派给 {@link RequestSignatureVerifier}。
 *
 * @author snowball
 * @version 1.0
 */
@Slf4j
@Aspect
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestSignAspect {

    private final GlobalProperties globalProperties;
    private final RequestSignatureVerifier signatureVerifier;

    /**
     * 使用默认 {@link RequestSignatureVerifier} 构造请求验签切面。
     *
     * @param globalProperties 全局配置属性（提供签名密钥）
     */
    public RequestSignAspect(GlobalProperties globalProperties) {
        this(globalProperties, new RequestSignatureVerifier());
    }

    /**
     * 使用自定义 {@link RequestSignatureVerifier} 构造请求验签切面。
     *
     * @param globalProperties 全局配置属性
     * @param signatureVerifier 请求签名与时间戳窗口校验器
     */
    public RequestSignAspect(GlobalProperties globalProperties, RequestSignatureVerifier signatureVerifier) {
        this.globalProperties = Objects.requireNonNull(globalProperties, "globalProperties");
        this.signatureVerifier = Objects.requireNonNull(signatureVerifier, "signatureVerifier");
    }

    /**
     * 匹配方法级或类级标注了 {@link RequestSign} 的切入点。
     */
    @Pointcut("@annotation(com.ddf.boot.common.mvc.requestsign.RequestSign)"
            + " || @within(com.ddf.boot.common.mvc.requestsign.RequestSign)")
    public void pointCut() {
    }

    /**
     * 在目标方法执行前校验请求签名与可选防重放时间戳窗口（{@code ignore = true} 时放行，无参或无有效可签字段时 fail-closed 拒绝）。
     *
     * @param joinPoint AOP 连接点
     */
    @Before("pointCut()")
    public void verify(JoinPoint joinPoint) {
        MethodSignature methodSignature = AopUtil.getJoinPointMethod(joinPoint);
        Object target = joinPoint.getTarget();
        Class<?> declaringClass = AopUtil.getJoinPointClass(joinPoint);
        Class<?> targetClass = target != null ? AopProxyUtils.ultimateTargetClass(target) : declaringClass;
        Method signatureMethod = methodSignature.getMethod();
        Method specificMethod = targetClass != null ? AopUtils.getMostSpecificMethod(signatureMethod, targetClass) :
                signatureMethod;
        RequestSign requestSign = resolveRequestSign(specificMethod, targetClass, signatureMethod, declaringClass);
        if (Objects.isNull(requestSign) || requestSign.ignore()) {
            return;
        }
        Object[] args = joinPoint.getArgs();
        if (args == null || args.length == 0) {
            log.warn(
                    "@RequestSign 验签失败：目标方法无入参，请移除 @RequestSign 或显式声明 @RequestSign(ignore = true), method = {}",
                    specificMethod);
            throw new BusinessException(BaseErrorCallbackCode.SIGN_ERROR);
        }

        Duration maxSkew = requestSign.nonce() ? Duration.ofSeconds(requestSign.nonceIntervalSeconds()) : null;
        int baseSignIndex = findBaseSignIndex(args);
        if (baseSignIndex >= 0) {
            BaseSign baseSign = (BaseSign) args[baseSignIndex];
            if (!hasExtraSerializableArg(args, baseSignIndex)) {
                signatureVerifier.verify(baseSign, baseSign.getSign(), globalProperties.getSignSecret(),
                        baseSign.getNonceTimestamp(), maxSkew);
                return;
            }
            String[] parameterNames = methodSignature.getParameterNames();
            if (parameterNames == null || parameterNames.length != args.length) {
                log.error(
                        "@RequestSign 验签失败：存在 BaseSign 以外的入参但无法解析方法参数名（请确保编译已开启 -parameters 参数）, method = {}",
                        specificMethod);
                throw new BusinessException(BaseErrorCallbackCode.SIGN_ERROR);
            }
            Map<String, Object> extraParams = new LinkedHashMap<>();
            for (int i = 0; i < args.length; i++) {
                if (i == baseSignIndex || isNonSerializableWebArg(args[i])) {
                    continue;
                }
                extraParams.put(parameterNames[i], args[i]);
            }
            Map<String, Object> mergedParams = new LinkedHashMap<>();
            if (!extraParams.isEmpty()) {
                mergedParams.putAll(toNormalizedMap(extraParams));
            }
            // BaseSign 自身字段优先级高于额外参数，避免同名外部参数覆盖签名源字段
            mergedParams.putAll(toNormalizedMap(baseSign));
            signatureVerifier.verify(mergedParams, baseSign.getSign(), globalProperties.getSignSecret(),
                    baseSign.getNonceTimestamp(), maxSkew);
            return;
        }

        String[] parameterNames = methodSignature.getParameterNames();
        if (parameterNames == null || parameterNames.length != args.length) {
            log.error("@RequestSign 验签失败：无法解析方法参数名（请确保编译已开启 -parameters 参数）, method = {}",
                    specificMethod);
            throw new BusinessException(BaseErrorCallbackCode.SIGN_ERROR);
        }
        Map<String, Object> paramMap = AopUtil.getSerializableParamMap(joinPoint);
        if (paramMap.isEmpty()) {
            log.warn(
                    "@RequestSign 验签失败：方法参数全部为不可序列化对象（如 HttpServletRequest/MultipartFile），请移除 @RequestSign 或显式声明 @RequestSign(ignore = true), method = {}",
                    specificMethod);
            throw new BusinessException(BaseErrorCallbackCode.SIGN_ERROR);
        }

        // 与 BaseSign 路径保持一致：开启 nonce 时先校验时间戳新鲜度，再校验签名
        if (maxSkew != null) {
            Object rawTs = paramMap.get(BaseSign.SELF_TIMESTAMP_FIELD);
            if (isIntegerNumber(rawTs)) {
                signatureVerifier.verifyTimestamp(((Number) rawTs).longValue(), maxSkew);
            } else {
                signatureVerifier.parseAndVerifyTimestamp(rawTs != null ? String.valueOf(rawTs) : null, maxSkew);
            }
        }
        Object rawSign = paramMap.get(BaseSign.SELF_SIGNATURE_FIELD);
        String sign = rawSign != null ? String.valueOf(rawSign) : null;
        // 通过 JSON 归一化将非 BaseSign POJO 参数展开为嵌套 Map/List，避免被 SignatureUtil.collectParams 静默跳过
        Map<String, Object> normalizedParamMap = toNormalizedMap(paramMap);
        signatureVerifier.verifySignature(normalizedParamMap, sign, globalProperties.getSignSecret());
    }

    private int findBaseSignIndex(Object[] args) {
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof BaseSign) {
                return i;
            }
        }
        return -1;
    }

    private boolean hasExtraSerializableArg(Object[] args, int baseSignIndex) {
        for (int i = 0; i < args.length; i++) {
            if (i == baseSignIndex) {
                continue;
            }
            if (args[i] != null && !isNonSerializableWebArg(args[i])) {
                return true;
            }
        }
        return false;
    }

    private boolean isNonSerializableWebArg(Object arg) {
        return arg instanceof ServletRequest || arg instanceof ServletResponse || arg instanceof MultipartFile
                || arg instanceof MultipartFile[];
    }

    private boolean isIntegerNumber(Object value) {
        return value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toNormalizedMap(Object source) {
        String json = JsonUtil.asString(source);
        Map<String, Object> map = JsonUtil.toBean(json, Map.class);
        return map != null ? map : Collections.emptyMap();
    }

    private RequestSign resolveRequestSign(Method specificMethod, Class<?> targetClass, Method signatureMethod,
            Class<?> declaringClass) {
        RequestSign requestSign = specificMethod != null ? AnnotatedElementUtils.findMergedAnnotation(specificMethod,
                RequestSign.class) : null;
        if (requestSign == null && targetClass != null) {
            requestSign = AnnotatedElementUtils.findMergedAnnotation(targetClass, RequestSign.class);
        }
        if (requestSign == null && signatureMethod != null && !signatureMethod.equals(specificMethod)) {
            requestSign = AnnotatedElementUtils.findMergedAnnotation(signatureMethod, RequestSign.class);
        }
        if (requestSign == null && declaringClass != null && !declaringClass.equals(targetClass)) {
            requestSign = AnnotatedElementUtils.findMergedAnnotation(declaringClass, RequestSign.class);
        }
        return requestSign;
    }
}
