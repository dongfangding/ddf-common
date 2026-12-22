package com.ddf.boot.common.alarm.transport;

import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于 JDK {@link HttpClient} 的默认 Lark 机器人传输实现。
 * <p>
 * 不依赖会输出未抑制 ERROR 日志的公共 HTTP / JSON 工具类，避免日志告警链路产生自激死循环；
 * 所有异常消息均对 Webhook URL 脱敏，避免泄露完整密钥路径。
 * </p>
 *
 * @author snowball
 * @version 1.0
 */
final class DefaultLarkTransport implements LarkTransport {

    static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(10);
    static final int MAX_ERROR_BODY_LENGTH = 500;

    private static final String TRUNCATED_SUFFIX = "...(truncated)";
    private static final Pattern USER_INFO_URL_PATTERN = Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)([^/@\\s]+)@");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final HttpClient httpClient;
    private final Duration requestTimeout;

    DefaultLarkTransport(HttpClient httpClient, Duration requestTimeout) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
    }

    static DefaultLarkTransport defaultInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public void send(String webhookUrl, Map<String, Object> payload) {
        String maskedUrl = maskWebhookUrl(webhookUrl);
        try {
            if (webhookUrl == null || webhookUrl.isBlank()) {
                throw new AlarmSendException("Lark 机器人 Webhook 地址为空");
            }
            URI uri = URI.create(webhookUrl.trim());
            String requestBody = OBJECT_MAPPER.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(requestTimeout)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int statusCode = response.statusCode();
            String body = response.body();
            if (statusCode < 200 || statusCode >= 300) {
                String safeBody = truncateErrorBody(sanitizeErrorMessage(body, webhookUrl, maskedUrl));
                throw new AlarmSendException("Lark 机器人发送消息失败, url=" + maskedUrl
                        + ", httpStatus=" + statusCode + ", body=" + safeBody);
            }
            if (body == null || body.isBlank()) {
                throw new AlarmSendException("Lark 机器人发送消息失败, url=" + maskedUrl + ", 返回结果为空");
            }
            Map<?, ?> resultMap = OBJECT_MAPPER.readValue(body, Map.class);
            Object code = resultMap != null ? resultMap.get("code") : null;
            if (!(code instanceof Number) || ((Number) code).intValue() != 0) {
                String safeBody = truncateErrorBody(sanitizeErrorMessage(body, webhookUrl, maskedUrl));
                throw new AlarmSendException("Lark 机器人发送消息失败, url=" + maskedUrl + ", 返回结果: " + safeBody);
            }
        } catch (AlarmSendException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AlarmSendException("Lark 机器人发送消息被中断, url=" + maskedUrl);
        } catch (Exception e) {
            String detail = truncateErrorBody(sanitizeErrorMessage(e.getMessage(), webhookUrl, maskedUrl));
            String message = "Lark 机器人发送消息异常, url=" + maskedUrl
                    + (detail != null && !detail.isEmpty() ? ", cause=" + detail : "");
            if (containsSensitiveInfo(e, webhookUrl)) {
                throw new AlarmSendException(message);
            }
            throw new AlarmSendException(message, e);
        }
    }

    /**
     * 对 Webhook URL 进行脱敏：保留协议、主机、端口及脱敏后的路径前缀，隐藏末尾密钥 token 段、用户信息与查询参数。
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
            if (path != null && !path.isEmpty() && !"/".equals(path)) {
                String trimmedPath = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
                int lastSlash = trimmedPath.lastIndexOf('/');
                if (lastSlash > 0) {
                    sb.append(trimmedPath, 0, lastSlash + 1).append("***");
                } else {
                    sb.append("/***");
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "<invalid-webhook-url>";
        }
    }

    static String truncateErrorBody(String body) {
        if (body == null || body.length() <= MAX_ERROR_BODY_LENGTH) {
            return body;
        }
        int cut = MAX_ERROR_BODY_LENGTH - TRUNCATED_SUFFIX.length();
        if (cut > 0 && Character.isHighSurrogate(body.charAt(cut - 1))) {
            cut--;
        }
        return body.substring(0, cut) + TRUNCATED_SUFFIX;
    }

    static String sanitizeErrorMessage(String rawMessage, String webhookUrl, String maskedUrl) {
        if (rawMessage == null || rawMessage.isEmpty()) {
            return rawMessage;
        }
        String sanitized = rawMessage;
        if (webhookUrl != null && !webhookUrl.isBlank()) {
            sanitized = sanitized.replace(webhookUrl, maskedUrl).replace(webhookUrl.trim(), maskedUrl);
            for (String userInfo : extractUserInfos(webhookUrl)) {
                sanitized = sanitized.replace(userInfo, "***");
            }
            String tokenSegment = extractTrailingPathSegment(webhookUrl);
            if (tokenSegment != null && !tokenSegment.isEmpty()) {
                sanitized = sanitized.replace(tokenSegment, "***");
            }
            String query = extractRawQuery(webhookUrl);
            if (query != null && !query.isEmpty()) {
                sanitized = sanitized.replace(query, "***");
            }
        }
        return USER_INFO_URL_PATTERN.matcher(sanitized).replaceAll("$1***@");
    }

    static boolean containsSensitiveInfo(Throwable throwable, String webhookUrl) {
        String trimmedUrl = webhookUrl == null ? "" : webhookUrl.trim();
        List<String> userInfos = trimmedUrl.isEmpty() ? List.of() : extractUserInfos(trimmedUrl);
        String tokenSegment = trimmedUrl.isEmpty() ? null : extractTrailingPathSegment(trimmedUrl);
        String query = trimmedUrl.isEmpty() ? null : extractRawQuery(trimmedUrl);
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
            if (tokenSegment != null && tokenSegment.length() >= 4 && msg.contains(tokenSegment)) {
                return true;
            }
            if (query != null && !query.isEmpty() && msg.contains(query)) {
                return true;
            }
            Matcher userInfoMatcher = USER_INFO_URL_PATTERN.matcher(msg);
            while (userInfoMatcher.find()) {
                if (!"***".equals(userInfoMatcher.group(2))) {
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

    private static String extractTrailingPathSegment(String webhookUrl) {
        try {
            URI uri = URI.create(webhookUrl.trim());
            String path = uri.getRawPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                return null;
            }
            String trimmedPath = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            int lastSlash = trimmedPath.lastIndexOf('/');
            return lastSlash >= 0 ? trimmedPath.substring(lastSlash + 1) : trimmedPath;
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractRawQuery(String webhookUrl) {
        try {
            URI uri = URI.create(webhookUrl.trim());
            return uri.getRawQuery();
        } catch (Exception e) {
            return null;
        }
    }

    private static final class Holder {
        private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .build();
        private static final DefaultLarkTransport INSTANCE = new DefaultLarkTransport(
                HTTP_CLIENT, DEFAULT_REQUEST_TIMEOUT);
    }
}
