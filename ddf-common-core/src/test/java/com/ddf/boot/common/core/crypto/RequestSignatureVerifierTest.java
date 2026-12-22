package com.ddf.boot.common.core.crypto;

import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import com.ddf.boot.common.core.util.SignatureUtil;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link RequestSignatureVerifier} 行为测试：固定时钟边界、防重放与平铺验签。
 */
class RequestSignatureVerifierTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC);
    private static final String SECRET = "abcdefghijklmnopqrstuvwxyz123456";

    private final RequestSignatureVerifier verifier = new RequestSignatureVerifier(FIXED_CLOCK);

    @Test
    void verifyTimestampShouldEnforceLowerAndUpperBounds() {
        Duration skew = Duration.ofSeconds(60);

        assertThatCode(() -> verifier.verifyTimestamp(NOW - 60_000L, skew)).doesNotThrowAnyException();
        assertThatCode(() -> verifier.verifyTimestamp(NOW + 60_000L, skew)).doesNotThrowAnyException();

        assertThatThrownBy(() -> verifier.verifyTimestamp(NOW - 60_001L, skew))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());

        assertThatThrownBy(() -> verifier.verifyTimestamp(NOW + 60_001L, skew))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
    }

    @Test
    void parseAndVerifyTimestampShouldRejectBlankOrInvalidNumber() {
        assertThat(verifier.parseAndVerifyTimestamp(String.valueOf(NOW), Duration.ofSeconds(10))).isEqualTo(NOW);

        assertThatThrownBy(() -> verifier.parseAndVerifyTimestamp("not-a-number", Duration.ofSeconds(10)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
        assertThatThrownBy(() -> verifier.parseAndVerifyTimestamp(" ", Duration.ofSeconds(10)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_TIMESTAMP_ERROR.getCode());
    }

    @Test
    void verifyShouldValidateFlattenedSignatureAndRejectTamperingOrBlankSecret() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("amount", 100);
        payload.put("orderId", "O-1");
        String sign = SignatureUtil.genSelfSignature(SECRET, payload);

        assertThatCode(() -> verifier.verify(payload, sign, SECRET, NOW, Duration.ofSeconds(30)))
                .doesNotThrowAnyException();

        payload.put("amount", 999);
        assertThatThrownBy(() -> verifier.verify(payload, sign, SECRET, NOW, Duration.ofSeconds(30)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        assertThatThrownBy(() -> verifier.verifySignature(payload, sign, ""))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }

    @Test
    void verifyTimestampShouldNotOverflowOnLargeDurationSkew() {
        Duration hugeSkew = Duration.ofSeconds(Long.MAX_VALUE / 2);

        assertThatCode(() -> verifier.verifyTimestamp(NOW, hugeSkew)).doesNotThrowAnyException();
        assertThatCode(() -> verifier.verifyTimestamp(0L, hugeSkew)).doesNotThrowAnyException();
        assertThatCode(() -> verifier.verifyTimestamp(Long.MAX_VALUE, hugeSkew)).doesNotThrowAnyException();
    }

    @Test
    void verifySignatureShouldValidateNestedMapAndListAndRejectNestedTampering() {
        Map<String, Object> buyer = new LinkedHashMap<>();
        buyer.put("id", "u-42");
        buyer.put("vip", true);

        Map<String, Object> item0 = new LinkedHashMap<>();
        item0.put("sku", "SKU-1");
        item0.put("qty", 2);
        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("sku", "SKU-2");
        item1.put("qty", 1);
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(item0);
        items.add(item1);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", "O-nested-1");
        payload.put("buyer", buyer);
        payload.put("items", items);
        payload.put("tags", new ArrayList<>(List.of("flash", "vip")));

        String sign = SignatureUtil.genSelfSignature(SECRET, payload, true);
        assertThatCode(() -> verifier.verifySignature(payload, sign, SECRET)).doesNotThrowAnyException();

        // 篡改嵌套 Map 字段应验签失败
        buyer.put("vip", false);
        assertThatThrownBy(() -> verifier.verifySignature(payload, sign, SECRET))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());

        // 恢复嵌套 Map，篡改嵌套 List 中元素字段应验签失败
        buyer.put("vip", true);
        assertThatCode(() -> verifier.verifySignature(payload, sign, SECRET)).doesNotThrowAnyException();
        item1.put("qty", 99);
        assertThatThrownBy(() -> verifier.verifySignature(payload, sign, SECRET))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(BaseErrorCallbackCode.SIGN_ERROR.getCode());
    }
}
