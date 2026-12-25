package com.ddf.boot.common.alarm.transport;

import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.dingtalk.api.DefaultDingTalkClient;
import com.dingtalk.api.request.OapiRobotSendRequest;
import com.dingtalk.api.response.OapiRobotSendResponse;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 钉钉机器人传输层 seam，生产环境委托钉钉 SDK，单元测试可直接注入内存实现断言完整报文。
 *
 * @author snowball
 * @version 1.0
 */
@FunctionalInterface
public interface DingTalkTransport {

    /**
     * 钉钉客户端默认连接超时时间（毫秒）。
     */
    int DEFAULT_CONNECT_TIMEOUT_MS = 5000;

    /**
     * 钉钉客户端默认读取超时时间（毫秒）。
     */
    int DEFAULT_READ_TIMEOUT_MS = 10000;

    /**
     * 异常信息中保留的响应体最大字符数，避免超大错误页污染日志。
     */
    int MAX_ERROR_BODY_LENGTH = 500;

    /**
     * 匹配钉钉 Webhook 查询参数中的敏感凭据（access_token 与 sign）。
     */
    Pattern SENSITIVE_PARAM_PATTERN = Pattern.compile("(?i)(access_token|sign)=([^&\\s,;\"'\\)\\]]+)");

    /**
     * 匹配 URL 中的 userInfo 凭据片段（如 {@code https://user:pass@host}）。
     */
    Pattern USER_INFO_URL_PATTERN = Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)([^/@\\s]+)@");

    /**
     * 发送钉钉机器人请求；失败时抛出 {@link AlarmSendException}。
     *
     * @param webhookUrl 已含 timestamp 与 sign 的完整请求地址
     * @param request 钉钉机器人请求体
     */
    void send(String webhookUrl, OapiRobotSendRequest request);

    /**
     * 默认生产传输适配器（基于 {@link DefaultDingTalkClient}）。
     * 关闭 SDK 内置日志并显式设置连接/读取超时，所有异常消息均对 Webhook URL、userInfo、access_token、sign 参数脱敏，
     * 截断超长响应体并在 cause 链含敏感信息时剥离原始 cause。
     */
    static DingTalkTransport defaultTransport() {
        return (webhookUrl, request) -> {
            String maskedUrl = maskWebhookUrl(webhookUrl);
            try {
                DefaultDingTalkClient client = createClient(webhookUrl);
                OapiRobotSendResponse rsp = client.execute(request);
                validateResponse(rsp, webhookUrl, maskedUrl);
            } catch (AlarmSendException e) {
                throw e;
            } catch (Exception e) {
                throw wrapException(webhookUrl, e);
            }
        };
    }

    /**
     * 创建并配置钉钉 SDK 客户端：禁用 SDK 日志输出，显式设置连接超时与读取超时。
     *
     * @param webhookUrl 完整 Webhook 地址
     * @return 已配置超时的 {@link DefaultDingTalkClient}
     */
    static DefaultDingTalkClient createClient(String webhookUrl) {
        DefaultDingTalkClient client = new DefaultDingTalkClient(webhookUrl);
        client.setNeedEnableLogger(false);
        client.setConnectTimeout(DEFAULT_CONNECT_TIMEOUT_MS);
        client.setReadTimeout(DEFAULT_READ_TIMEOUT_MS);
        return client;
    }

    /**
     * 校验钉钉机器人响应：显式要求 {@code errcode == 0}，避免非 JSON 响应导致 {@code errcode == null} 时被误判为成功。
     *
     * @param rsp 钉钉响应对象
     * @param webhookUrl 原始 Webhook 地址（仅用于脱敏匹配）
     * @param maskedUrl 脱敏后的 Webhook 地址
     */
    static void validateResponse(OapiRobotSendResponse rsp, String webhookUrl, String maskedUrl) {
        if (rsp == null || !Long.valueOf(0L).equals(rsp.getErrcode())) {
            String errCode = rsp != null ? String.valueOf(rsp.getErrcode()) : "null";
            String errMsg = rsp != null ? sanitizeErrorMessage(rsp.getErrmsg(), webhookUrl, maskedUrl) :
                    "empty response";
            String body = rsp != null ? truncateErrorBody(sanitizeErrorMessage(rsp.getBody(), webhookUrl, maskedUrl)) :
                    "";
            throw new AlarmSendException(
                    "钉钉机器人消息发送失败, url=" + maskedUrl + ", errcode=" + errCode + ", errmsg=" + errMsg
                            + ", body=" + body);
        }
    }

    /**
     * 截断超长错误响应体，最多保留 {@link #MAX_ERROR_BODY_LENGTH} 个字符，避免切分 UTF-16 代理对。
     *
     * @param body 响应体文本
     * @return 截断后的文本
     */
    static String truncateErrorBody(String body) {
        if (body == null || body.length() <= MAX_ERROR_BODY_LENGTH) {
            return body;
        }
        String suffix = "...(truncated)";
        int cut = MAX_ERROR_BODY_LENGTH - suffix.length();
        if (cut > 0 && Character.isHighSurrogate(body.charAt(cut - 1))) {
            cut--;
        }
        return body.substring(0, cut) + suffix;
    }

    /**
     * 将传输异常包装为脱敏后的 {@link AlarmSendException}；若异常链包含敏感凭据则剥离原始 cause。
     *
     * @param webhookUrl 原始 Webhook 地址
     * @param e 原始异常
     * @return 脱敏后的告警发送异常
     */
    static AlarmSendException wrapException(String webhookUrl, Exception e) {
        String maskedUrl = maskWebhookUrl(webhookUrl);
        String detail = truncateErrorBody(sanitizeErrorMessage(e.getMessage(), webhookUrl, maskedUrl));
        String message = "钉钉机器人消息发送异常, url=" + maskedUrl + (detail != null && !detail.isEmpty() ?
                ", cause=" + detail : "");
        if (containsSensitiveInfo(e, webhookUrl)) {
            return new AlarmSendException(message);
        }
        return new AlarmSendException(message, e);
    }

    /**
     * 对钉钉 Webhook URL 脱敏：保留协议、主机、端口与路径，隐藏用户信息与全部查询参数（含 access_token、sign）。
     *
     * @param webhookUrl 原始 Webhook 地址
     * @return 脱敏后的地址描述
     */
    static String maskWebhookUrl(String webhookUrl) {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return "";
        }
        try {
            URI uri = URI.create(webhookUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return "<invalid-webhook-url>";
            }
            StringBuilder sb = new StringBuilder();
            sb.append(scheme).append("://").append(host);
            if (uri.getPort() > 0) {
                sb.append(':').append(uri.getPort());
            }
            String path = uri.getRawPath();
            if (path != null && !path.isEmpty()) {
                sb.append(path);
            }
            if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) {
                sb.append("?***");
            }
            return sb.toString();
        } catch (Exception e) {
            return "<invalid-webhook-url>";
        }
    }

    private static String sanitizeErrorMessage(String rawMessage, String webhookUrl, String maskedUrl) {
        if (rawMessage == null || rawMessage.isEmpty()) {
            return rawMessage;
        }
        String sanitized = rawMessage;
        if (webhookUrl != null && !webhookUrl.isBlank()) {
            sanitized = sanitized.replace(webhookUrl, maskedUrl).replace(webhookUrl.trim(), maskedUrl);
            for (String userInfo : extractUserInfos(webhookUrl)) {
                sanitized = sanitized.replace(userInfo, "***");
            }
            String query = extractRawQuery(webhookUrl);
            if (query != null && !query.isEmpty()) {
                sanitized = sanitized.replace(query, "***");
            }
            for (String secretValue : extractSensitiveValues(webhookUrl)) {
                sanitized = sanitized.replace(secretValue, "***");
            }
        }
        sanitized = USER_INFO_URL_PATTERN.matcher(sanitized).replaceAll("$1***@");
        return SENSITIVE_PARAM_PATTERN.matcher(sanitized).replaceAll("$1=***");
    }

    private static boolean containsSensitiveInfo(Throwable throwable, String webhookUrl) {
        String trimmedUrl = webhookUrl == null ? "" : webhookUrl.trim();
        String query = trimmedUrl.isEmpty() ? null : extractRawQuery(trimmedUrl);
        List<String> userInfos = trimmedUrl.isEmpty() ? List.of() : extractUserInfos(trimmedUrl);
        List<String> sensitiveValues = trimmedUrl.isEmpty() ? List.of() : extractSensitiveValues(trimmedUrl);
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            String msg = current.getMessage();
            if (msg == null) {
                continue;
            }
            if (!trimmedUrl.isEmpty() && msg.contains(trimmedUrl)) {
                return true;
            }
            for (String userInfo : userInfos) {
                if (!userInfo.isEmpty() && msg.contains(userInfo)) {
                    return true;
                }
            }
            if (query != null && !query.isEmpty() && msg.contains(query)) {
                return true;
            }
            for (String value : sensitiveValues) {
                if (value.length() >= 4 && msg.contains(value)) {
                    return true;
                }
            }
            Matcher userInfoMatcher = USER_INFO_URL_PATTERN.matcher(msg);
            while (userInfoMatcher.find()) {
                if (!"***".equals(userInfoMatcher.group(2))) {
                    return true;
                }
            }
            Matcher matcher = SENSITIVE_PARAM_PATTERN.matcher(msg);
            while (matcher.find()) {
                if (!"***".equals(matcher.group(2))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> extractUserInfos(String webhookUrl) {
        List<String> values = new ArrayList<>();
        try {
            URI uri = URI.create(webhookUrl.trim());
            String rawUserInfo = uri.getRawUserInfo();
            if (rawUserInfo != null && !rawUserInfo.isEmpty() && !"***".equals(rawUserInfo)) {
                values.add(rawUserInfo);
                String decoded = uri.getUserInfo();
                if (decoded != null && !decoded.isEmpty() && !decoded.equals(rawUserInfo)) {
                    values.add(decoded);
                }
            }
        } catch (Exception e) {
            Matcher matcher = USER_INFO_URL_PATTERN.matcher(webhookUrl);
            while (matcher.find()) {
                String rawUserInfo = matcher.group(2);
                if (rawUserInfo != null && !rawUserInfo.isEmpty() && !"***".equals(rawUserInfo)) {
                    values.add(rawUserInfo);
                }
            }
        }
        return values;
    }

    private static String extractRawQuery(String webhookUrl) {
        try {
            URI uri = URI.create(webhookUrl.trim());
            return uri.getRawQuery();
        } catch (Exception e) {
            int idx = webhookUrl.indexOf('?');
            return idx >= 0 && idx < webhookUrl.length() - 1 ? webhookUrl.substring(idx + 1).trim() : null;
        }
    }

    private static List<String> extractSensitiveValues(String webhookUrl) {
        List<String> values = new ArrayList<>();
        Matcher matcher = SENSITIVE_PARAM_PATTERN.matcher(webhookUrl);
        while (matcher.find()) {
            String rawValue = matcher.group(2);
            if (rawValue != null && !rawValue.isEmpty() && !"***".equals(rawValue)) {
                values.add(rawValue);
                try {
                    String decoded = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
                    if (!decoded.equals(rawValue) && !decoded.isEmpty()) {
                        values.add(decoded);
                    }
                } catch (Exception ignored) {
                    // 非法编码时仅使用原始参数值脱敏
                }
            }
        }
        return values;
    }
}
