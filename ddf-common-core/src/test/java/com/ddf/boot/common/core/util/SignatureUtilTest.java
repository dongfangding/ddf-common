package com.ddf.boot.common.core.util;

import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.api.model.common.request.BaseSign;
import java.util.concurrent.TimeUnit;
import lombok.Data;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * {@link SignatureUtil} 签名生成与验证测试。
 * <p>{@code SignatureUtil} 的加签/验签均以 {@code secretKey} 作为入参，不依赖 Spring
 * 上下文，因此可直接进行单元测试。</p>
 *
 * @author snowball
 */
class SignatureUtilTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    @DisplayName("生成签名后验签应通过")
    void generateAndVerifySelfSignatureRoundTrip() {
        SignRequest request = new SignRequest();
        request.setName("snowball");
        request.setAge(30);
        request.setNonceTimestamp(System.currentTimeMillis());

        String sign = SignatureUtil.genSelfSignature(SECRET, request);
        request.setSign(sign);

        assertThat(SignatureUtil.verifySelfSignature(request, sign, SECRET)).isTrue();
    }

    @Test
    @DisplayName("篡改数据后验签应失败")
    void tamperedDataFailsVerification() {
        SignRequest request = new SignRequest();
        request.setName("snowball");
        request.setAge(30);
        request.setNonceTimestamp(System.currentTimeMillis());

        String sign = SignatureUtil.genSelfSignature(SECRET, request);
        request.setSign(sign);

        request.setName("hacker");

        assertThat(SignatureUtil.verifySelfSignature(request, sign, SECRET)).isFalse();
    }

    @Test
    @DisplayName("过期时间戳应被拒绝（重放校验）")
    void expiredTimestampRejected() {
        SignRequest request = new SignRequest();
        request.setName("snowball");
        request.setAge(30);
        request.setNonceTimestamp(System.currentTimeMillis() - TimeUnit.SECONDS.toMillis(600));
        request.setSign(SignatureUtil.genSelfSignature(SECRET, request));

        BusinessException exception = catchThrowableOfType(
                () -> SignatureUtil.verifySelfSignature(request, SECRET, 300), BusinessException.class);

        assertThat(exception).isNotNull();
        assertThat(exception.getCode()).isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
    }

    @Test
    @DisplayName("未来时间戳应被拒绝（重放校验）")
    void futureTimestampRejected() {
        SignRequest request = new SignRequest();
        request.setName("snowball");
        request.setAge(30);
        request.setNonceTimestamp(System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(600));
        request.setSign(SignatureUtil.genSelfSignature(SECRET, request));

        BusinessException exception = catchThrowableOfType(
                () -> SignatureUtil.verifySelfSignature(request, SECRET, 300), BusinessException.class);

        assertThat(exception).isNotNull();
        assertThat(exception.getCode()).isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
    }

    /**
     * 测试用签名请求对象，实现 {@link BaseSign} 以携带签名与时间戳字段。
     */
    @Data
    static class SignRequest implements BaseSign {

        private String name;

        private Integer age;

        private String sign;

        private Long nonceTimestamp;
    }
}
