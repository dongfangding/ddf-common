package com.ddf.boot.common.alarm.notify;

import com.ddf.boot.common.alarm.channel.AlarmChannel;
import com.ddf.boot.common.alarm.config.ExceptionAlarmProperties;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.core.event.GlobalExceptionEvent;
import com.ddf.boot.common.core.event.GlobalExceptionEventPayload;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link CodeExceptionNotify} 端到端行为测试：脱敏、开关、错误码/消息/URL 忽略与静默窗口去重。
 */
class CodeExceptionNotifyTest {

    @Test
    @DisplayName("告警消息不包含请求参数/请求体/请求头等敏感信息，并通过分发器投递")
    void shouldDispatchSanitizedMessageWithoutSensitivePayload() {
        List<AlarmMessage> delivered = new ArrayList<>();
        CodeExceptionNotify notify = createNotify(new ExceptionAlarmProperties(), delivered, null);

        GlobalExceptionEventPayload payload = basePayload("/api/login", "E001", "登录失败");
        payload.setParameterMap(Map.of("password", new String[] {"secret-pwd"}));
        payload.setBody("{\"password\":\"secret-body\"}");
        payload.setClientHeaderMap(Map.of("Authorization", "Bearer token-123"));

        notify.onApplicationEvent(new GlobalExceptionEvent(this, payload));

        assertThat(delivered).hasSize(1);
        AlarmMessage message = delivered.get(0);
        String full = String.join("\n", message.getLines());
        assertThat(message.getTitle()).isEqualTo("代码异常告警");
        assertThat(message.getScene()).isEqualTo(AlarmScene.CODE_EXCEPTION);
        assertThat(message.getDedupKey()).isEqualTo("exception:demo-app:E001");
        assertThat(full).contains("/api/login", "demo-app", "登录失败");
        assertThat(full).doesNotContain("secret-pwd", "secret-body", "token-123", "Authorization");
    }

    @Test
    @DisplayName("应按 enabled、ignoreUrlList、ignoreCodeOrMessageList 与静默窗口过滤告警")
    void shouldHonorIgnoreRulesAndSilenceWindow() {
        ExceptionAlarmProperties props = new ExceptionAlarmProperties();
        props.setEnabled(true);
        props.setIgnoreUrlList(List.of("/health/check"));
        props.setIgnoreCodeOrMessageList(List.of("E_IGNORED", "已知降级错误"));

        List<AlarmMessage> delivered = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        CodeExceptionNotify notify = createNotify(props, delivered, seenKeys);

        // 命中 ignoreUrlList
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/health/check", "E500", "err")));
        // 命中 ignoreCode
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/pay", "E_IGNORED", "err")));
        // 命中 ignoreMessage
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/pay", "E999", "已知降级错误")));
        // 正常事件触发一次，同错误码第二次被静默
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/order", "E500", "db error")));
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/order", "E500", "db error")));

        assertThat(delivered).hasSize(1);
        assertThat(delivered.get(0).getDedupKey()).isEqualTo("exception:demo-app:E500");

        // 关闭总开关后不再触发
        props.setEnabled(false);
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/order", "E501", "another")));
        assertThat(delivered).hasSize(1);
    }

    @Test
    @DisplayName("去重键应包含应用维度、对无错误码的长消息哈希截短，并兼容时间戳为空")
    void shouldScopeDedupKeyByAppHashLongMessageAndHandleNullTimestamp() {
        List<AlarmMessage> delivered = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        CodeExceptionNotify notify = createNotify(new ExceptionAlarmProperties(), delivered, seenKeys);

        GlobalExceptionEventPayload appA = basePayload("/api/a", "E500", "err");
        appA.setApplicationName("service-a");
        GlobalExceptionEventPayload appB = basePayload("/api/b", "E500", "err");
        appB.setApplicationName("service-b");

        notify.onApplicationEvent(new GlobalExceptionEvent(this, appA));
        notify.onApplicationEvent(new GlobalExceptionEvent(this, appB));
        assertThat(delivered).hasSize(2);
        assertThat(delivered.get(0).getDedupKey()).isEqualTo("exception:service-a:E500");
        assertThat(delivered.get(1).getDedupKey()).isEqualTo("exception:service-b:E500");

        String longStack = "java.lang.NullPointerException: boom\n" + "\tat com.example.Foo.bar(Foo.java:42)\n".repeat(
                50);
        GlobalExceptionEventPayload noCode = basePayload("/api/c", null, longStack);
        noCode.setTimestamps(null);
        notify.onApplicationEvent(new GlobalExceptionEvent(this, noCode));

        assertThat(delivered).hasSize(3);
        String hashedDedupKey = delivered.get(2).getDedupKey();
        assertThat(hashedDedupKey).isEqualTo("exception:demo-app:msg:" + CodeExceptionNotify.sha256Hex16(longStack));
        assertThat(hashedDedupKey).doesNotContain("NullPointerException");
        assertThat(hashedDedupKey.length()).isLessThan(64);
    }

    @Test
    @DisplayName(
            "应支持 ignoreUrlList Ant 风格匹配、errorMessage 子串匹配堆栈与 errorCode 精确匹配，且不输出 null 字符串")
    void shouldSupportAntUrlPatternSubstringErrorMessageExactCodeAndNoNullConcatenation() {
        ExceptionAlarmProperties props = new ExceptionAlarmProperties();
        props.setEnabled(true);
        props.setIgnoreUrlList(java.util.Arrays.asList(null, "  ", "/actuator/**", "/api/*/ping"));
        props.setIgnoreCodeOrMessageList(java.util.Arrays.asList(null, "  ", "E5", "已知降级错误"));

        List<AlarmMessage> delivered = new ArrayList<>();
        CodeExceptionNotify notify = createNotify(props, delivered, null);

        // Ant 风格 URL 命中
        notify.onApplicationEvent(
                new GlobalExceptionEvent(this, basePayload("/actuator/health/readiness", "E500", "err")));
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/v1/ping", "E500", "err")));
        // errorMessage 为多行堆栈且包含关键字 -> 应忽略
        String multilineStack =
                "com.example.BizException: 触发已知降级错误\n\tat com.example.PayService.pay(PayService.java:42)";
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/pay", "E999", multilineStack)));
        // errorCode 保持精确匹配："E5" 不应误伤 "E500"
        notify.onApplicationEvent(new GlobalExceptionEvent(this, basePayload("/api/pay", "E500", "real db failure")));

        assertThat(delivered).hasSize(1);
        assertThat(delivered.get(0).getDedupKey()).isEqualTo("exception:demo-app:E500");

        // 全空可选字段不应拼接出 "null"
        GlobalExceptionEventPayload sparse = new GlobalExceptionEventPayload();
        sparse.setErrorCode("E503");
        AlarmMessage sparseMsg = notify.buildMessage(sparse);
        assertThat(String.join("\n", sparseMsg.getLines())).doesNotContain("null");
    }

    private CodeExceptionNotify createNotify(ExceptionAlarmProperties props, List<AlarmMessage> delivered,
            Set<String> seenKeys) {
        AlarmChannel inMemoryChannel = new AlarmChannel() {
            @Override
            public String getChannelType() {
                return "memory";
            }

            @Override
            public boolean isEnabled(AlarmScene scene, String routeKey) {
                return true;
            }

            @Override
            public void send(AlarmMessage message) {
                delivered.add(message);
            }
        };
        AlarmDispatcher dispatcher = new AlarmDispatcher(List.of(inMemoryChannel),
                seenKeys == null ? null : (key, window) -> seenKeys.add(key), Runnable::run, Duration.ofMinutes(5));
        return new CodeExceptionNotify(props, dispatcher);
    }

    private GlobalExceptionEventPayload basePayload(String url, String errorCode, String errorMessage) {
        GlobalExceptionEventPayload payload = new GlobalExceptionEventPayload();
        payload.setUrl(url);
        payload.setHost("10.0.0.1");
        payload.setApplicationName("demo-app");
        payload.setProfile("prod");
        payload.setTimestamps(1_700_000_000_000L);
        payload.setErrorCode(errorCode);
        payload.setErrorMessage(errorMessage);
        payload.setImei("imei-123");
        payload.setUid("uid-123");
        payload.setOs("android");
        payload.setIsGatewayDispatch(Boolean.TRUE);
        return payload;
    }
}
