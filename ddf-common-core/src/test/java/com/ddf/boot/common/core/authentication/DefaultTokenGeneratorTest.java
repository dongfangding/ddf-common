package com.ddf.boot.common.core.authentication;

import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.exception.UnauthorizedException;
import com.ddf.boot.common.api.model.authentication.AuthenticateToken;
import com.ddf.boot.common.api.model.authentication.UserClaim;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.GlobalCrypto;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link DefaultTokenGenerator} 纯内存行为测试（零 Spring 容器、零静态全局状态）：
 * 覆盖签发、解析、缓存比对、过期/篡改拒绝与动态密钥热刷新。
 */
class DefaultTokenGeneratorTest {

    private static final String AES_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void createTokenThenCheckTokenRoundTripWithoutCache() {
        GlobalProperties props = new GlobalProperties();
        props.setAesSecret(AES_SECRET);
        DefaultTokenGenerator generator = new DefaultTokenGenerator(new GlobalCrypto(props), null, null);

        AuthenticateToken created = generator.createToken(UserClaim.mockUser("10086"));

        assertThat(created.getToken()).isNotBlank();
        assertThat(generator.getUserClaim(created.getToken()).getUserId()).isEqualTo("10086");
        assertThat(generator.checkToken(created.getToken()).getUserClaim().getUserId()).isEqualTo("10086");
    }

    @Test
    void checkTokenShouldEnforceCacheMatchAndRejectExpiredOrMismatchedToken() {
        GlobalProperties props = new GlobalProperties();
        props.setAesSecret(AES_SECRET);
        InMemoryTokenCache cache = new InMemoryTokenCache();
        DefaultTokenGenerator generator = new DefaultTokenGenerator(new GlobalCrypto(props), cache, null);

        String token1 = generator.createToken(UserClaim.mockUser("10086")).getToken();
        assertThat(generator.checkToken(token1).getUserClaim().getUserId()).isEqualTo("10086");

        // 新登录覆写缓存后，旧 token 应失效
        String token2 = generator.createToken(UserClaim.mockUser("10086")).getToken();
        assertThatThrownBy(() -> generator.checkToken(token1))
                .isInstanceOf(UnauthorizedException.class);
        assertThat(generator.checkToken(token2).getUserClaim().getUserId()).isEqualTo("10086");

        // 缓存清空后应提示过期
        cache.clear();
        assertThatThrownBy(() -> generator.checkToken(token2))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void shouldRejectMalformedOrTamperedTokenAndReflectKeyRotation() {
        GlobalProperties props = new GlobalProperties();
        props.setAesSecret(AES_SECRET);
        DefaultTokenGenerator generator = new DefaultTokenGenerator(new GlobalCrypto(props), null, null);

        assertThatThrownBy(() -> generator.getUserClaim("not-a-valid-token"))
                .isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> generator.checkToken("not-a-valid-token"))
                .isInstanceOf(BusinessException.class);

        String oldToken = generator.createToken(UserClaim.mockUser("u1")).getToken();
        // 模拟 @RefreshScope 密钥热刷新
        props.setAesSecret("fedcba9876543210fedcba9876543210");
        assertThatThrownBy(() -> generator.getUserClaim(oldToken))
                .isInstanceOf(UnauthorizedException.class);

        String newToken = generator.createToken(UserClaim.mockUser("u1")).getToken();
        assertThat(generator.checkToken(newToken).getUserClaim().getUserId()).isEqualTo("u1");
    }

    @Test
    void checkTokenShouldRejectNullOrBlankUserIdClaim() {
        GlobalProperties props = new GlobalProperties();
        props.setAesSecret(AES_SECRET);
        GlobalCrypto crypto = new GlobalCrypto(props);
        DefaultTokenGenerator generator = new DefaultTokenGenerator(crypto, null, null);

        // 构造解密出空白 userId 的合法 AES 令牌
        String blankUserToken = generator.createToken(UserClaim.mockUser("   ")).getToken();
        assertThatThrownBy(() -> generator.checkToken(blankUserToken))
                .isInstanceOf(UnauthorizedException.class);

        // 构造解密出 JSON "null" 的合法 AES 令牌（userClaim == null）
        String nullClaimToken = AuthenticateToken.of(
                crypto.aesEncryptHex("u"), crypto.aesEncryptHex("null")).getToken();
        assertThatThrownBy(() -> generator.checkToken(nullClaimToken))
                .isInstanceOf(UnauthorizedException.class);
    }

    private static class InMemoryTokenCache implements TokenCache {
        private final Map<String, String> store = new HashMap<>();

        @Override
        public void setToken(UserClaim userClaim, AuthenticateToken authenticateToken) {
            store.put(userClaim.getUserId(), authenticateToken.getToken());
        }

        @Override
        public String getToken(String userId) {
            return store.get(userId);
        }

        @Override
        public void refreshToken(String userId, String token) {
            store.put(userId, token);
        }

        void clear() {
            store.clear();
        }
    }
}
