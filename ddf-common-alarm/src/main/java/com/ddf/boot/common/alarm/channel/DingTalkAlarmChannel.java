package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.alarm.config.DingTalkProperties;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.alarm.transport.DingTalkTransport;
import com.dingtalk.api.request.OapiRobotSendRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.binary.Base64;
import org.apache.commons.lang3.StringUtils;

/**
 * 钉钉告警渠道深适配器：统一负责按场景路由配置、每日配额控制、Markdown 渲染与截断、HmacSHA256 加签及传输投递。
 *
 * @author snowball
 * @version 1.0
 */
@Slf4j
public class DingTalkAlarmChannel implements AlarmChannel {

    static final int MAX_MARKDOWN_BYTES = 16_000;
    private static final String DEFAULT_TITLE = "告警通知";
    private static final String DEFAULT_CONTENT = "无告警内容";
    private static final String TRUNCATION_NOTICE = "\n>内容过长已截断 \n";
    private static final String DINGTALK_ROBOT_URL =
            "https://oapi.dingtalk.com/robot/send?sign=%s&timestamp=%s&access_token=%s";

    private final DingTalkProperties properties;
    private final String applicationName;
    private final DingTalkTransport transport;
    private final ChannelQuotaControl quotaControl;
    private final Clock clock;

    /**
     * 使用系统默认时钟构造钉钉告警渠道。
     *
     * @param properties 钉钉机器人配置属性
     * @param applicationName 当前应用名称
     * @param transport 钉钉消息传输器
     * @param quotaControl 可选每日配额控制器
     */
    public DingTalkAlarmChannel(DingTalkProperties properties, String applicationName, DingTalkTransport transport,
            ChannelQuotaControl quotaControl) {
        this(properties, applicationName, transport, quotaControl, Clock.systemDefaultZone());
    }

    /**
     * 使用自定义时钟构造钉钉告警渠道（便于单元测试固定签名时间戳）。
     *
     * @param properties 钉钉机器人配置属性
     * @param applicationName 当前应用名称
     * @param transport 钉钉消息传输器
     * @param quotaControl 可选每日配额控制器
     * @param clock 时钟实例
     */
    public DingTalkAlarmChannel(DingTalkProperties properties, String applicationName, DingTalkTransport transport,
            ChannelQuotaControl quotaControl, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.applicationName = applicationName;
        this.transport = Objects.requireNonNull(transport, "transport");
        this.quotaControl = quotaControl;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String getChannelType() {
        return "dingtalk";
    }

    @Override
    public boolean isEnabled(AlarmScene scene, String routeKey) {
        DingTalkProperties.Properties p = resolveProperties(scene, routeKey);
        return p != null && p.isEnabled() && StringUtils.isNotBlank(p.getAccessToken()) && StringUtils.isNotBlank(
                p.getSecret());
    }

    @Override
    public void send(AlarmMessage message) {
        if (message == null) {
            return;
        }
        AlarmScene scene = message.getScene() != null ? message.getScene() : AlarmScene.CODE_EXCEPTION;
        DingTalkProperties.Properties p = resolveProperties(scene, message.getRouteKey());
        if (p == null || !p.isEnabled() || StringUtils.isBlank(p.getAccessToken()) || StringUtils.isBlank(
                p.getSecret())) {
            return;
        }
        enforceDailyQuota(scene, p.getAccessToken());
        String title = StringUtils.defaultIfBlank(message.getTitle(), DEFAULT_TITLE);
        String markdown = StringUtils.defaultIfBlank(renderMarkdown(message),
                StringUtils.defaultIfBlank(message.getTitle(), DEFAULT_CONTENT));
        OapiRobotSendRequest request = buildMarkdownRequest(title, markdown, message.isAtAll());
        String webhookUrl = buildSignedUrl(p.getSecret(), p.getAccessToken());
        transport.send(webhookUrl, request);
    }

    private void enforceDailyQuota(AlarmScene scene, String accessToken) {
        Integer dailyLimit = properties.getDailyLimit();
        if (quotaControl == null || dailyLimit == null || dailyLimit <= 0) {
            return;
        }
        String quotaKey = getChannelType() + ":" + scene.name() + ":" + shortTokenHash(accessToken);
        boolean acquired;
        try {
            acquired = quotaControl.tryAcquireDailyQuota(quotaKey, dailyLimit);
        } catch (AlarmSendException e) {
            throw e;
        } catch (Exception e) {
            log.warn("钉钉每日配额检查异常，降级放行告警, quotaKey={}, dailyLimit={}", quotaKey, dailyLimit, e);
            return;
        }
        if (!acquired) {
            throw new AlarmSendException("钉钉机器人发送消息失败，今日发送次数已达到上限(" + dailyLimit + ")");
        }
    }

    static String shortTokenHash(String accessToken) {
        if (StringUtils.isBlank(accessToken)) {
            return "unknown";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(accessToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private DingTalkProperties.Properties resolveProperties(AlarmScene scene, String routeKey) {
        if (AlarmScene.BIZ_RESOURCE == scene) {
            return properties.getBizProperties(routeKey);
        }
        String key = StringUtils.defaultIfBlank(routeKey, applicationName);
        return properties.getCodeProperties(key);
    }

    private String renderMarkdown(AlarmMessage message) {
        StringBuilder sb = new StringBuilder();
        int[] usedBytes = new int[] {0};
        boolean truncated = false;
        if (message.isStructured()) {
            if (StringUtils.isNotBlank(message.getTitle()) && !appendChunk(sb, usedBytes,
                    "# " + message.getTitle() + ": \n")) {
                truncated = true;
            }
            if (!truncated && message.getOverview() != null && !message.getOverview().isEmpty()) {
                if (!appendChunk(sb, usedBytes, "## 概览: \n")) {
                    truncated = true;
                } else {
                    for (AlarmMessage.Field field : message.getOverview()) {
                        if (field == null) {
                            continue;
                        }
                        if (!appendChunk(sb, usedBytes, ">" + field.getLabel() + ": " + field.getValue() + " \n")) {
                            truncated = true;
                            break;
                        }
                    }
                }
            }
            if (!truncated && message.getSections() != null) {
                for (AlarmMessage.Section section : message.getSections()) {
                    if (section == null) {
                        continue;
                    }
                    if (StringUtils.isNotBlank(section.getTitle()) && !appendChunk(sb, usedBytes,
                            "### " + section.getTitle() + " \n")) {
                        truncated = true;
                        break;
                    }
                    if (section.getItems() != null) {
                        for (String item : section.getItems()) {
                            if (!appendChunk(sb, usedBytes, "* " + StringUtils.defaultString(item) + " \n")) {
                                truncated = true;
                                break;
                            }
                        }
                        if (truncated) {
                            break;
                        }
                    }
                    if (section.getFieldRows() != null) {
                        for (List<AlarmMessage.Field> row : section.getFieldRows()) {
                            String formattedRow = formatFieldRow(row);
                            if (formattedRow != null && !appendChunk(sb, usedBytes, formattedRow)) {
                                truncated = true;
                                break;
                            }
                        }
                        if (truncated) {
                            break;
                        }
                    }
                }
            }
            if (!truncated && message.getLines() != null && !message.getLines().isEmpty()) {
                for (String line : message.getLines()) {
                    if (!appendChunk(sb, usedBytes, StringUtils.defaultString(line) + " \n")) {
                        truncated = true;
                        break;
                    }
                }
            }
        } else {
            List<String> lines = message.getLines();
            if (lines != null && !lines.isEmpty()) {
                for (int i = 0; i < lines.size(); i++) {
                    String chunk = (i > 0 ? "\n" : "") + StringUtils.defaultString(lines.get(i));
                    if (!appendChunk(sb, usedBytes, chunk)) {
                        truncated = true;
                        break;
                    }
                }
            }
        }
        if (truncated) {
            int noticeBytes = Utf8ContentTruncator.utf8ByteLength(TRUNCATION_NOTICE);
            int maxBodyBytes = MAX_MARKDOWN_BYTES - noticeBytes;
            if (usedBytes[0] > maxBodyBytes) {
                String trimmed = Utf8ContentTruncator.truncateByUtf8Bytes(sb.toString(), maxBodyBytes);
                sb.setLength(0);
                sb.append(trimmed);
            }
            sb.append(TRUNCATION_NOTICE);
        }
        return sb.toString();
    }

    private boolean appendChunk(StringBuilder sb, int[] usedBytes, String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return true;
        }
        int chunkBytes = Utf8ContentTruncator.utf8ByteLength(chunk);
        if (usedBytes[0] + chunkBytes <= MAX_MARKDOWN_BYTES) {
            sb.append(chunk);
            usedBytes[0] += chunkBytes;
            return true;
        }
        int remaining = MAX_MARKDOWN_BYTES - usedBytes[0];
        if (remaining > 0) {
            String cut = Utf8ContentTruncator.truncateByUtf8Bytes(chunk, remaining);
            sb.append(cut);
            usedBytes[0] += Utf8ContentTruncator.utf8ByteLength(cut);
        }
        return false;
    }

    private String formatFieldRow(List<AlarmMessage.Field> row) {
        if (row == null || row.isEmpty()) {
            return null;
        }
        List<AlarmMessage.Field> validFields = row.stream().filter(Objects::nonNull).toList();
        if (validFields.isEmpty()) {
            return null;
        }
        AlarmMessage.Field first = validFields.get(0);
        if (validFields.size() == 1) {
            return "* " + first.getLabel() + ": " + first.getValue() + " \n";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("* ").append(first.getValue());
        for (int i = 1; i < validFields.size(); i++) {
            AlarmMessage.Field field = validFields.get(i);
            sb.append(" | ").append(field.getLabel()).append(": ").append(field.getValue());
        }
        sb.append(" \n");
        return sb.toString();
    }

    private OapiRobotSendRequest buildMarkdownRequest(String title, String content, boolean atAll) {
        OapiRobotSendRequest req = new OapiRobotSendRequest();
        OapiRobotSendRequest.Markdown markdown = new OapiRobotSendRequest.Markdown();
        markdown.setTitle(title);
        markdown.setText(content);
        OapiRobotSendRequest.At at = new OapiRobotSendRequest.At();
        at.setIsAtAll(atAll);
        at.setAtUserIds(Collections.emptyList());
        req.setMsgtype("markdown");
        req.setMarkdown(markdown);
        req.setAt(at);
        return req;
    }

    private String buildSignedUrl(String secret, String accessToken) {
        try {
            long timestamp = clock.millis();
            String stringToSign = timestamp + "\n" + secret;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signData = mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
            String sign = URLEncoder.encode(new String(Base64.encodeBase64(signData), StandardCharsets.UTF_8),
                    StandardCharsets.UTF_8);
            return DINGTALK_ROBOT_URL.formatted(sign, timestamp, accessToken);
        } catch (Exception e) {
            throw new AlarmSendException("计算钉钉机器人签名失败: " + e.getMessage(), e);
        }
    }
}
