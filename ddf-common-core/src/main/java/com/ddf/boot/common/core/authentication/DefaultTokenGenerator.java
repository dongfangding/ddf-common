package com.ddf.boot.common.core.authentication;

import cn.hutool.core.util.StrUtil;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.exception.UnauthorizedException;
import com.ddf.boot.common.api.model.authentication.AuthenticateCheckResult;
import com.ddf.boot.common.api.model.authentication.AuthenticateToken;
import com.ddf.boot.common.api.model.authentication.UserClaim;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.core.constant.CoreExceptionCode;
import com.ddf.boot.common.core.crypto.GlobalCrypto;
import com.ddf.boot.common.core.event.LoginSuccessEvent;
import com.ddf.boot.common.core.event.TokenRefreshEvent;
import com.ddf.boot.common.core.util.PreconditionUtil;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.lang.Nullable;

/**
 * 默认令牌签发器（深模块）：经构造显式注入 {@link GlobalCrypto}、可选 {@link TokenCache} 与可选
 * {@link ApplicationEventPublisher}，零静态全局状态依赖，可直接纯内存实例化单测。
 */
@Slf4j
public class DefaultTokenGenerator implements TokenGenerator {

    private final GlobalCrypto globalCrypto;
    @Nullable
    private final TokenCache tokenCache;
    @Nullable
    private final ApplicationEventPublisher eventPublisher;

    public DefaultTokenGenerator(GlobalCrypto globalCrypto, @Nullable TokenCache tokenCache,
            @Nullable ApplicationEventPublisher eventPublisher) {
        this.globalCrypto = Objects.requireNonNull(globalCrypto, "globalCrypto");
        this.tokenCache = tokenCache;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public AuthenticateToken createToken(UserClaim userClaim) {
        final String originUserClaimStr = JsonUtil.asString(userClaim);
        final AuthenticateToken authenticateToken = AuthenticateToken.of(
                globalCrypto.aesEncryptHex(userClaim.getUserId()),
                globalCrypto.aesEncryptHex(originUserClaimStr));
        if (Objects.nonNull(tokenCache)) {
            tokenCache.setToken(userClaim, authenticateToken);
        }
        if (Objects.nonNull(eventPublisher)) {
            eventPublisher.publishEvent(new LoginSuccessEvent(this, userClaim));
        }
        return authenticateToken;
    }

    @Override
    public UserClaim getUserClaim(String token) {
        UserClaim claim;
        try {
            final AuthenticateToken tokenObj = AuthenticateToken.fromToken(token);
            final String originDetailsToken = globalCrypto.aesDecryptStr(tokenObj.getDetailsToken());
            claim = JsonUtil.toBean(originDetailsToken, UserClaim.class);
            if (Objects.isNull(claim)) {
                throw new UnauthorizedException(CoreExceptionCode.ILLEGAL_TOKEN);
            }
        } catch (Exception e) {
            throw new UnauthorizedException(CoreExceptionCode.ILLEGAL_TOKEN);
        }
        return claim;
    }

    @Override
    public AuthenticateCheckResult checkToken(String token) {
        try {
            final AuthenticateToken authenticateToken = AuthenticateToken.fromToken(token);
            final String originDetailsToken = globalCrypto.aesDecryptStr(authenticateToken.getDetailsToken());
            UserClaim userClaim = JsonUtil.toBean(originDetailsToken, UserClaim.class);
            if (Objects.isNull(userClaim) || StrUtil.isBlank(userClaim.getUserId())) {
                throw new UnauthorizedException(CoreExceptionCode.ILLEGAL_TOKEN);
            }
            String userId = userClaim.getUserId();
            if (Objects.nonNull(tokenCache)) {
                final String cacheToken = tokenCache.getToken(userId);
                PreconditionUtil.checkArgument(StrUtil.isNotBlank(cacheToken),
                        new UnauthorizedException(CoreExceptionCode.TOKEN_EXPIRED));
                PreconditionUtil.checkArgument(MessageDigest.isEqual(cacheToken.getBytes(StandardCharsets.UTF_8),
                                token.getBytes(StandardCharsets.UTF_8)),
                        new UnauthorizedException(CoreExceptionCode.TOKEN_EXPIRED));
            }
            return AuthenticateCheckResult.of(authenticateToken, userClaim);
        } catch (Exception e) {
            if (e instanceof UnauthorizedException) {
                throw e;
            }
            log.error("[{}].checkToken().called with exception => e:{}", "解析token失败", e.toString());
            throw new BusinessException(CoreExceptionCode.ILLEGAL_TOKEN);
        }
    }

    @Override
    public void refreshToken(String userId, String token) {
        if (Objects.nonNull(tokenCache)) {
            tokenCache.refreshToken(userId, token);
        }
        if (Objects.nonNull(eventPublisher)) {
            eventPublisher.publishEvent(new TokenRefreshEvent(this, userId));
        }
    }
}
