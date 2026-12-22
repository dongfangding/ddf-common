package com.ddf.boot.common.core.authentication;

import com.ddf.boot.common.api.model.authentication.UserClaim;
import com.ddf.boot.common.core.config.GlobalProperties;
import com.ddf.boot.common.core.crypto.GlobalCrypto;
import com.ddf.boot.common.core.event.LoginSuccessEvent;
import com.ddf.boot.common.core.event.TokenRefreshEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link DefaultTokenGenerator} 认证生命周期事件纯内存测试（无需启动 Spring 容器或反射清理静态字段）。
 */
class TokenGeneratorEventTest {

    private static final String AES_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void createTokenPublishesLoginSuccessEvent() {
        List<Object> published = new ArrayList<>();
        DefaultTokenGenerator generator = newGenerator(published::add);

        generator.createToken(UserClaim.mockUser("10086"));

        assertThat(published).hasSize(1);
        assertThat(published.get(0)).isInstanceOf(LoginSuccessEvent.class);
        assertThat(((LoginSuccessEvent) published.get(0)).getUserClaim().getUserId()).isEqualTo("10086");
    }

    @Test
    void refreshTokenPublishesTokenRefreshEvent() {
        List<Object> published = new ArrayList<>();
        DefaultTokenGenerator generator = newGenerator(published::add);

        generator.refreshToken("10086", "dummy-token");

        assertThat(published).hasSize(1);
        assertThat(published.get(0)).isInstanceOf(TokenRefreshEvent.class);
        assertThat(((TokenRefreshEvent) published.get(0)).getUserId()).isEqualTo("10086");
    }

    private DefaultTokenGenerator newGenerator(ApplicationEventPublisher publisher) {
        GlobalProperties props = new GlobalProperties();
        props.setAesSecret(AES_SECRET);
        return new DefaultTokenGenerator(new GlobalCrypto(props), null, publisher);
    }
}
