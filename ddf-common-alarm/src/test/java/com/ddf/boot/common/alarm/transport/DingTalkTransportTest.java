package com.ddf.boot.common.alarm.transport;

import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.dingtalk.api.DefaultDingTalkClient;
import com.dingtalk.api.request.OapiRobotSendRequest;
import com.dingtalk.api.response.OapiRobotSendResponse;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link DingTalkTransport} URL 脱敏与异常 cause 剥离行为测试。
 */
class DingTalkTransportTest {

    @Test
    void shouldMaskWebhookUrlQueryParameters() {
        assertThat(DingTalkTransport.maskWebhookUrl(
                "https://oapi.dingtalk.com/robot/send?sign=secSign123%3D&timestamp=1700000000000&access_token=topSecretToken999"))
                .isEqualTo("https://oapi.dingtalk.com/robot/send?***");
        assertThat(DingTalkTransport.maskWebhookUrl(
                "https://user:pass@oapi.dingtalk.com:8443/robot/send?access_token=tok"))
                .isEqualTo("https://oapi.dingtalk.com:8443/robot/send?***");
        assertThat(DingTalkTransport.maskWebhookUrl("not a valid url ?access_token=tok"))
                .isEqualTo("<invalid-webhook-url>");
        assertThat(DingTalkTransport.maskWebhookUrl("   ")).isEmpty();
        assertThat(DingTalkTransport.maskWebhookUrl(null)).isEmpty();
    }

    @Test
    void shouldSanitizeSensitiveCredentialsAndStripCauseWhenCauseContainsSecrets() {
        String token = "secret-dingtalk-token-888";
        String sign = "signedValue%2Bxyz%3D";
        String url = "https://oapi.dingtalk.com/robot/send?sign=" + sign
                + "&timestamp=1700000000000&access_token=" + token;
        RuntimeException root = new RuntimeException("connect failed to " + url);
        RuntimeException wrapper = new RuntimeException("request error for access_token=" + token + " and sign=" + sign, root);

        AlarmSendException ex = DingTalkTransport.wrapException(url, wrapper);

        assertThat(ex.getMessage())
                .contains("https://oapi.dingtalk.com/robot/send?***")
                .doesNotContain(token)
                .doesNotContain(sign)
                .doesNotContain("signedValue+xyz=");
        assertThat(ex.getCause()).isNull();
    }

    @Test
    void shouldPreserveCauseWhenNoSensitiveInfoPresent() {
        String url = "https://oapi.dingtalk.com/robot/send?sign=secSign123&timestamp=1700000000000&access_token=secretToken999";
        RuntimeException cause = new RuntimeException("Read timed out");

        AlarmSendException ex = DingTalkTransport.wrapException(url, cause);

        assertThat(ex.getMessage())
                .contains("https://oapi.dingtalk.com/robot/send?***")
                .contains("Read timed out")
                .doesNotContain("secretToken999")
                .doesNotContain("secSign123");
        assertThat(ex.getCause()).isSameAs(cause);
    }

    @Test
    void shouldConfigureTimeoutsOnDefaultDingTalkClient() {
        DefaultDingTalkClient client = DingTalkTransport.createClient(
                "https://oapi.dingtalk.com/robot/send?access_token=tok&sign=sig");

        assertThat(client.getConnectTimeout()).isEqualTo(DingTalkTransport.DEFAULT_CONNECT_TIMEOUT_MS);
        assertThat(client.getReadTimeout()).isEqualTo(DingTalkTransport.DEFAULT_READ_TIMEOUT_MS);
    }

    @Test
    void shouldRequireExplicitZeroErrcodeInsteadOfSdkIsSuccess() {
        String url = "https://oapi.dingtalk.com/robot/send?sign=secSign123&access_token=secretToken999";
        String maskedUrl = DingTalkTransport.maskWebhookUrl(url);

        OapiRobotSendResponse ok = new OapiRobotSendResponse();
        ok.setErrcode(0L);
        ok.setErrmsg("ok");
        DingTalkTransport.validateResponse(ok, url, maskedUrl);

        // 钉钉 SDK 的 isSuccess() 在 errcode == null 时会错误返回 true，必须显式校验 errcode == 0
        OapiRobotSendResponse nullErrCode = new OapiRobotSendResponse();
        nullErrCode.setBody("<html>502 Bad Gateway access_token=secretToken999</html>");
        assertThat(nullErrCode.isSuccess()).isTrue();
        assertThatThrownBy(() -> DingTalkTransport.validateResponse(nullErrCode, url, maskedUrl))
                .isInstanceOf(AlarmSendException.class)
                .hasMessageContaining("errcode=null")
                .hasMessageNotContaining("secretToken999");

        assertThatThrownBy(() -> DingTalkTransport.validateResponse(null, url, maskedUrl))
                .isInstanceOf(AlarmSendException.class)
                .hasMessageContaining("errcode=null");
    }

    @Test
    void shouldTruncateAndSanitizeOversizedErrorBodyAndUserInfo() {
        String userInfo = "admin:superSecretPass";
        String token = "dingtalk-token-8888";
        String url = "https://" + userInfo + "@oapi.dingtalk.com/robot/send?access_token=" + token + "&sign=abc";
        String maskedUrl = DingTalkTransport.maskWebhookUrl(url);

        OapiRobotSendResponse failed = new OapiRobotSendResponse();
        failed.setErrcode(310000L);
        failed.setErrmsg("failed for " + userInfo);
        failed.setBody("prefix " + userInfo + " access_token=" + token + " " + "x".repeat(900));

        assertThatThrownBy(() -> DingTalkTransport.validateResponse(failed, url, maskedUrl))
                .isInstanceOf(AlarmSendException.class)
                .hasMessageContaining("...(truncated)")
                .hasMessageNotContaining(userInfo)
                .hasMessageNotContaining(token)
                .satisfies(ex -> {
                    int bodyIdx = ex.getMessage().indexOf("body=");
                    assertThat(bodyIdx).isPositive();
                    String bodyPart = ex.getMessage().substring(bodyIdx + "body=".length());
                    assertThat(bodyPart.length()).isLessThanOrEqualTo(DingTalkTransport.MAX_ERROR_BODY_LENGTH);
                });

        // 验证代理对不被切分
        String emojiBody = "a".repeat(DingTalkTransport.MAX_ERROR_BODY_LENGTH - 15) + "\uD83D\uDD25" + "b".repeat(100);
        String truncated = DingTalkTransport.truncateErrorBody(emojiBody);
        assertThat(truncated.length()).isLessThanOrEqualTo(DingTalkTransport.MAX_ERROR_BODY_LENGTH);
        assertThat(truncated).endsWith("...(truncated)");
        String prefix = truncated.substring(0, truncated.length() - "...(truncated)".length());
        assertThat(Character.isHighSurrogate(prefix.charAt(prefix.length() - 1))).isFalse();

        // 验证异常链包含 userInfo 时被脱敏并剥离 cause
        RuntimeException userInfoCause = new RuntimeException("proxy rejected https://" + userInfo + "@proxy.local");
        AlarmSendException wrapped = DingTalkTransport.wrapException(url, userInfoCause);
        assertThat(wrapped.getMessage()).doesNotContain(userInfo);
        assertThat(wrapped.getCause()).isNull();
    }

    @Test
    void shouldHandleRealHttpServerSuccessMissingErrcodeAndHtmlErrorPageInDefaultTransport() throws IOException {
        HttpServer okServer = startServer(200, "{\"errcode\":0,\"errmsg\":\"ok\"}");
        try {
            String url = "http://127.0.0.1:" + okServer.getAddress().getPort()
                    + "/robot/send?sign=secSign&timestamp=1700000000000&access_token=tok123456";
            OapiRobotSendRequest req = new OapiRobotSendRequest();
            req.setMsgtype("text");
            DingTalkTransport.defaultTransport().send(url, req);
        } finally {
            okServer.stop(0);
        }

        // JSON 响应缺失 errcode 时 SDK isSuccess() 会返回 true，必须因 errcode=null 抛错并脱敏截断 body
        String missingCodeToken = "missing-code-token-888";
        String missingCodeBody = "{\"status\":502,\"detail\":\"" + missingCodeToken + " " + "M".repeat(800) + "\"}";
        HttpServer missingCodeServer = startServer(200, missingCodeBody);
        try {
            String url = "http://127.0.0.1:" + missingCodeServer.getAddress().getPort()
                    + "/robot/send?sign=secSign&timestamp=1700000000000&access_token=" + missingCodeToken;
            OapiRobotSendRequest req = new OapiRobotSendRequest();
            req.setMsgtype("text");
            assertThatThrownBy(() -> DingTalkTransport.defaultTransport().send(url, req))
                    .isInstanceOf(AlarmSendException.class)
                    .hasMessageContaining("errcode=null")
                    .hasMessageContaining("...(truncated)")
                    .hasMessageNotContaining(missingCodeToken);
        } finally {
            missingCodeServer.stop(0);
        }

        // 非 JSON HTML 错误页解析抛 ApiException 时，wrapException 也应脱敏并截断超长错误页
        String secretToken = "html-secret-token-999";
        String htmlError = "<html><body>502 Bad Gateway " + secretToken + " " + "E".repeat(800) + "</body></html>";
        HttpServer htmlServer = startServer(200, htmlError);
        try {
            String url = "http://127.0.0.1:" + htmlServer.getAddress().getPort()
                    + "/robot/send?sign=secSign&timestamp=1700000000000&access_token=" + secretToken;
            OapiRobotSendRequest req = new OapiRobotSendRequest();
            req.setMsgtype("text");
            assertThatThrownBy(() -> DingTalkTransport.defaultTransport().send(url, req))
                    .isInstanceOf(AlarmSendException.class)
                    .hasMessageContaining("...(truncated)")
                    .hasMessageNotContaining(secretToken)
                    .satisfies(ex -> assertThat(ex.getMessage().length())
                            .isLessThan(DingTalkTransport.MAX_ERROR_BODY_LENGTH + 150));
        } finally {
            htmlServer.stop(0);
        }
    }

    @Test
    void shouldNotLeakCredentialsWhenDefaultTransportFailsOnInvalidUrl() {
        String token = "super-secret-token-777";
        String sign = "super-secret-sign-666";
        String invalidUrl = "https://oapi.dingtalk.com/robot/send?sign=" + sign + "&access_token=" + token + " invalid";

        assertThatThrownBy(() -> DingTalkTransport.defaultTransport().send(invalidUrl, new OapiRobotSendRequest()))
                .isInstanceOf(AlarmSendException.class)
                .hasMessageContaining("<invalid-webhook-url>")
                .hasMessageNotContaining(token)
                .hasMessageNotContaining(sign)
                .satisfies(ex -> {
                    for (Throwable t = ex; t != null; t = t.getCause()) {
                        if (t.getMessage() != null) {
                            assertThat(t.getMessage()).doesNotContain(token).doesNotContain(sign);
                        }
                    }
                });
    }

    private HttpServer startServer(int statusCode, String responseBody) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/robot/send", exchange -> {
            exchange.getRequestBody().readAllBytes();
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
