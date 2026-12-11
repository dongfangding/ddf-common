package com.ddf.boot.common.alarm.notify;

import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.core.event.GlobalExceptionEventPayload;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link CodeExceptionNotify#buildMessage(GlobalExceptionEventPayload)} 脱敏回归测试。
 * <p>验证告警消息不再拼接请求参数（parameterMap）、请求体（body）、客户端请求头（clientHeaderMap）
 * 等敏感信息，避免凭证 / 密码 / token 泄露到告警渠道。</p>
 *
 * @author snowball
 */
class CodeExceptionNotifyTest {

    /**
     * buildMessage 为 private，通过反射直接调用，避免依赖线程池/渠道/频率控制等无关依赖。
     */
    private AlarmMessage buildMessage(GlobalExceptionEventPayload payload) throws Exception {
        // buildMessage 不依赖构造器注入的任何字段，这里传 null 即可
        CodeExceptionNotify notify = new CodeExceptionNotify(null, null, null, null);
        Method method = CodeExceptionNotify.class.getDeclaredMethod("buildMessage", GlobalExceptionEventPayload.class);
        method.setAccessible(true);
        return (AlarmMessage) method.invoke(notify, payload);
    }

    private String joinLines(List<String> lines) {
        return String.join("\n", lines);
    }

    @Test
    @DisplayName("告警消息不包含请求参数/请求体/请求头等敏感信息")
    void buildMessageShouldNotContainSensitivePayload() throws Exception {
        GlobalExceptionEventPayload payload = new GlobalExceptionEventPayload();
        // 非敏感字段，正常应输出
        payload.setUrl("/api/login");
        payload.setHost("10.0.0.1");
        payload.setApplicationName("demo-app");
        payload.setProfile("prod");
        payload.setTimestamps(System.currentTimeMillis());
        payload.setErrorCode("E001");
        payload.setErrorMessage("登录失败");
        payload.setImei("imei-123");
        payload.setUid("uid-123");
        payload.setOs("android");
        payload.setIsGatewayDispatch(Boolean.TRUE);
        // 敏感字段，修复后不应出现在告警消息里
        payload.setParameterMap(Map.of("password", new String[] {"secret-pwd"}));
        payload.setBody("{\"password\":\"secret-body\"}");
        payload.setClientHeaderMap(Map.of("Authorization", "Bearer token-123"));

        AlarmMessage message = buildMessage(payload);
        String full = joinLines(message.getLines());

        assertThat(message.getTitle()).isEqualTo("代码异常告警");
        // 非敏感字段保留
        assertThat(full).contains("/api/login").contains("demo-app").contains("登录失败");
        // 敏感信息被脱敏
        assertThat(full).doesNotContain("secret-pwd")
                .doesNotContain("secret-body")
                .doesNotContain("token-123")
                .doesNotContain("Authorization");
    }
}
