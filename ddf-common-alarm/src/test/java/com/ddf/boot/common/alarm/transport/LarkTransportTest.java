package com.ddf.boot.common.alarm.transport;

import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link LarkTransport} 与 {@link DefaultLarkTransport} 传输封装及 URL 脱敏行为测试。
 */
class LarkTransportTest {

    @Test
    void shouldMaskWebhookUrlTokenAndQueryParameters() {
        assertThat(DefaultLarkTransport.maskWebhookUrl(
                "https://open.larksuite.com/open-apis/bot/v2/hook/secret-token-12345"))
                .isEqualTo("https://open.larksuite.com/open-apis/bot/v2/hook/***");
        assertThat(DefaultLarkTransport.maskWebhookUrl(
                "https://open.feishu.cn:8443/open-apis/bot/v2/hook/secret-token-12345/?sign=abc"))
                .isEqualTo("https://open.feishu.cn:8443/open-apis/bot/v2/hook/***");
        assertThat(DefaultLarkTransport.maskWebhookUrl(
                "https://user:pass@open.larksuite.com/secret-token"))
                .isEqualTo("https://open.larksuite.com/***");
        assertThat(DefaultLarkTransport.maskWebhookUrl("not a valid url /secret-token"))
                .isEqualTo("<invalid-webhook-url>");
        assertThat(DefaultLarkTransport.maskWebhookUrl("   ")).isEmpty();
        assertThat(DefaultLarkTransport.maskWebhookUrl(null)).isEmpty();
    }

    @Test
    void shouldPostJsonAndSucceedWhenResponseCodeIsZero() throws IOException {
        AtomicReference<String> receivedBody = new AtomicReference<>();
        AtomicReference<String> receivedContentType = new AtomicReference<>();
        HttpServer server = startServer(200, "{\"code\":0,\"msg\":\"success\"}", receivedBody, receivedContentType);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort()
                    + "/open-apis/bot/v2/hook/super-secret-token";
            LarkTransport.defaultTransport().send(url, Map.of("msg_type", "post", "timestamp", 1700000000L));

            assertThat(receivedContentType.get()).contains("application/json");
            assertThat(receivedBody.get()).contains("\"msg_type\":\"post\"").contains("1700000000");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void shouldMaskWebhookUrlWhenLarkReturnsNonZeroCode() throws IOException {
        HttpServer server = startServer(200, "{\"code\":19024,\"msg\":\"Key Words Not Found\"}",
                new AtomicReference<>(), new AtomicReference<>());
        try {
            String secretToken = "very-secret-webhook-token-999";
            String url = "http://127.0.0.1:" + server.getAddress().getPort()
                    + "/open-apis/bot/v2/hook/" + secretToken;

            assertThatThrownBy(() -> LarkTransport.defaultTransport().send(url, Map.of("msg_type", "post")))
                    .isInstanceOf(AlarmSendException.class)
                    .hasMessageContaining("/open-apis/bot/v2/hook/***")
                    .hasMessageContaining("19024")
                    .hasMessageNotContaining(secretToken);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void shouldMaskWebhookUrlOnNon2xxHttpStatus() throws IOException {
        HttpServer server = startServer(502, "bad gateway", new AtomicReference<>(), new AtomicReference<>());
        try {
            String secretToken = "another-secret-token-777";
            String url = "http://127.0.0.1:" + server.getAddress().getPort()
                    + "/open-apis/bot/v2/hook/" + secretToken;

            assertThatThrownBy(() -> LarkTransport.defaultTransport().send(url, Map.of("msg_type", "post")))
                    .isInstanceOf(AlarmSendException.class)
                    .hasMessageContaining("httpStatus=502")
                    .hasMessageContaining("/open-apis/bot/v2/hook/***")
                    .hasMessageNotContaining(secretToken);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void shouldSanitizeAndTruncateOversizedNon2xxAndNonZeroResponseBodies() throws IOException {
        String secretToken = "echoed-secret-token-12345";
        String userInfo = "botuser:botSecret999";
        String longNon2xx = "error from https://" + userInfo + "@proxy.internal/hook/" + secretToken + " " + "x".repeat(800);
        HttpServer server502 = startServer(502, longNon2xx, new AtomicReference<>(), new AtomicReference<>());
        try {
            String url = "http://127.0.0.1:" + server502.getAddress().getPort()
                    + "/open-apis/bot/v2/hook/" + secretToken;

            assertThatThrownBy(() -> LarkTransport.defaultTransport().send(url, Map.of("msg_type", "post")))
                    .isInstanceOf(AlarmSendException.class)
                    .hasMessageContaining("httpStatus=502")
                    .hasMessageContaining("...(truncated)")
                    .hasMessageNotContaining(secretToken)
                    .hasMessageNotContaining(userInfo)
                    .satisfies(ex -> {
                        int bodyIdx = ex.getMessage().indexOf("body=");
                        assertThat(bodyIdx).isPositive();
                        String bodyPart = ex.getMessage().substring(bodyIdx + "body=".length());
                        assertThat(bodyPart.length()).isLessThanOrEqualTo(DefaultLarkTransport.MAX_ERROR_BODY_LENGTH);
                    });
        } finally {
            server502.stop(0);
        }

        String longNonZero = "{\"code\":19024,\"msg\":\"reject " + secretToken + " " + "y".repeat(800) + "\"}";
        HttpServer serverErr = startServer(200, longNonZero, new AtomicReference<>(), new AtomicReference<>());
        try {
            String url = "http://127.0.0.1:" + serverErr.getAddress().getPort()
                    + "/open-apis/bot/v2/hook/" + secretToken;

            assertThatThrownBy(() -> LarkTransport.defaultTransport().send(url, Map.of("msg_type", "post")))
                    .isInstanceOf(AlarmSendException.class)
                    .hasMessageContaining("...(truncated)")
                    .hasMessageNotContaining(secretToken)
                    .satisfies(ex -> {
                        int idx = ex.getMessage().indexOf("返回结果: ");
                        assertThat(idx).isPositive();
                        String bodyPart = ex.getMessage().substring(idx + "返回结果: ".length());
                        assertThat(bodyPart.length()).isLessThanOrEqualTo(DefaultLarkTransport.MAX_ERROR_BODY_LENGTH);
                    });
        } finally {
            serverErr.stop(0);
        }
    }

    @Test
    void shouldRedactUserInfoInSanitizeErrorMessageAndDetectSensitiveCause() {
        String userInfo = "alice:secretPass123";
        String url = "https://" + userInfo + "@open.larksuite.com/open-apis/bot/v2/hook/secret-token-xyz";
        String masked = DefaultLarkTransport.maskWebhookUrl(url);

        String sanitized = DefaultLarkTransport.sanitizeErrorMessage(
                "auth failed for " + userInfo + " via https://bob:otherPass@proxy.local/api", url, masked);
        assertThat(sanitized)
                .doesNotContain(userInfo)
                .doesNotContain("bob:otherPass")
                .contains("https://***@proxy.local/api");

        RuntimeException withUserInfo = new RuntimeException("failed connecting with " + userInfo);
        assertThat(DefaultLarkTransport.containsSensitiveInfo(withUserInfo, url)).isTrue();

        RuntimeException withOtherUrlUserInfo = new RuntimeException("proxy https://bob:otherPass@proxy.local failed");
        assertThat(DefaultLarkTransport.containsSensitiveInfo(withOtherUrlUserInfo,
                "https://open.larksuite.com/open-apis/bot/v2/hook/tok")).isTrue();
    }

    @Test
    void shouldNotLeakWebhookTokenOnInvalidUrlOrNetworkFailure() {
        String invalidUrl = "https://open.larksuite.com/open-apis/bot/v2/hook/secret token with space";
        assertThatThrownBy(() -> LarkTransport.defaultTransport().send(invalidUrl, Map.of("msg_type", "post")))
                .isInstanceOf(AlarmSendException.class)
                .hasMessageContaining("<invalid-webhook-url>")
                .hasMessageNotContaining("secret token")
                .satisfies(ex -> {
                    for (Throwable t = ex; t != null; t = t.getCause()) {
                        assertThat(t.getMessage()).doesNotContain("secret token");
                    }
                });
    }

    private HttpServer startServer(int statusCode, String responseBody,
            AtomicReference<String> receivedBody, AtomicReference<String> receivedContentType) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/open-apis/bot/v2/hook/", exchange -> {
            receivedContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(statusCode, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        return server;
    }
}
