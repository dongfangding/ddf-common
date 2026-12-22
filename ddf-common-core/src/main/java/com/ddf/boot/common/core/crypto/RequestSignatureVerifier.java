package com.ddf.boot.common.core.crypto;

import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.core.util.SignatureUtil;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.apache.commons.lang3.StringUtils;
import org.springframework.lang.Nullable;

/**
 * 统一请求验签与防重放校验器（深模块）。
 * <p>
 * 默认复用 {@link DateUtils#CLOCK} 获取全局一致的当前时间，测试可显式注入固定 {@link Clock}；
 * 统一承担时间戳上下界防重放与 {@code flatten=true} 平铺签名校验，供认证拦截与 {@code @RequestSign} 切面共同复用。
 * </p>
 *
 * @author snowball
 * @version 1.0
 */
public class RequestSignatureVerifier {

    private final Clock clock;

    /**
     * 使用全局默认时钟 {@link DateUtils#CLOCK} 构造验签器。
     */
    public RequestSignatureVerifier() {
        this(DateUtils.CLOCK);
    }

    /**
     * 使用指定时钟构造验签器（便于单元测试固定当前时间）。
     *
     * @param clock 用于时间戳窗口校验的时钟，不能为空
     */
    public RequestSignatureVerifier(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * 校验毫秒级时间戳是否处于 {@code [now - maxSkew, now + maxSkew]} 允许窗口内。
     */
    public void verifyTimestamp(long timestampMillis, Duration maxSkew) {
        if (maxSkew == null || maxSkew.isNegative()) {
            throw new BusinessException(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR);
        }
        if (Duration.between(Instant.ofEpochMilli(timestampMillis), clock.instant()).abs().compareTo(maxSkew) > 0) {
            throw new BusinessException(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR);
        }
    }

    /**
     * 安全解析字符串形式的毫秒时间戳并执行防重放窗口校验。
     */
    public long parseAndVerifyTimestamp(@Nullable String rawTimestamp, Duration maxSkew) {
        if (StringUtils.isBlank(rawTimestamp)) {
            throw new BusinessException(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR);
        }
        final long parsed;
        try {
            parsed = Long.parseLong(rawTimestamp.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR);
        }
        verifyTimestamp(parsed, maxSkew);
        return parsed;
    }

    /**
     * 强制平铺（{@code flatten=true}）校验请求参数签名。
     */
    public void verifySignature(Object payload, @Nullable String signature, @Nullable String secret) {
        if (StringUtils.isBlank(signature) || StringUtils.isBlank(secret)) {
            throw new BusinessException(BaseErrorCallbackCode.SIGN_ERROR);
        }
        if (!SignatureUtil.verifySelfSignature(payload, signature, secret, true)) {
            throw new BusinessException(BaseErrorCallbackCode.SIGN_ERROR);
        }
    }

    /**
     * 组合执行可选的时间戳防重放校验与强制签名校验。
     */
    public void verify(Object payload, @Nullable String signature, @Nullable String secret,
            @Nullable Long timestampMillis, @Nullable Duration maxSkew) {
        if (maxSkew != null) {
            if (timestampMillis == null) {
                throw new BusinessException(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR);
            }
            verifyTimestamp(timestampMillis, maxSkew);
        }
        verifySignature(payload, signature, secret);
    }
}
