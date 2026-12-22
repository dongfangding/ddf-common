package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.alarm.config.LarkProperties;
import com.ddf.boot.common.alarm.enums.AlarmLevel;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.alarm.model.LarkTag;
import com.ddf.boot.common.alarm.transport.LarkTransport;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apache.commons.codec.binary.Base64;
import org.apache.commons.lang3.StringUtils;

/**
 * Lark 告警渠道深适配器：统一负责按场景路由配置、按消息形态选择 Post 富文本或 Interactive 卡片渲染（含元素上限截断）、
 * HmacSHA256 加签及传输投递。
 *
 * @author snowball
 * @version 1.0
 */
public class LarkAlarmChannel implements AlarmChannel {

    /**
     * Lark 卡片最多容纳的元素数（平台上限约 50，留出余量避免被拒收）。
     */
    static final int MAX_CARD_ELEMENTS = 40;

    /**
     * Lark Post 富文本最大累计 UTF-8 字节预算，避免超长中文/堆栈触发平台报文超限。
     */
    static final int MAX_POST_BYTES = 16_000;

    /**
     * Lark Interactive 卡片单个文本块最大 UTF-8 字节预算。
     */
    static final int MAX_CARD_BLOCK_BYTES = 6_000;

    /**
     * Lark Interactive 卡片累计文本最大 UTF-8 字节预算。
     */
    static final int MAX_CARD_TOTAL_BYTES = 20_000;

    private static final String DEFAULT_TITLE = "告警通知";
    private static final String DEFAULT_CONTENT = "无告警内容";
    private static final String POST_TRUNCATION_NOTICE = "内容过长已截断";
    private static final String CARD_BLOCK_TRUNCATION_NOTICE = "\n**内容过长已截断**";
    private static final String CARD_TRUNCATION_NOTICE = "**内容过长已截断**";

    private final LarkProperties properties;
    private final String applicationName;
    private final LarkTransport transport;
    private final Clock clock;

    /**
     * 使用系统默认时钟构造飞书告警渠道。
     *
     * @param properties 飞书机器人配置属性
     * @param applicationName 当前应用名称
     * @param transport 飞书消息传输器
     */
    public LarkAlarmChannel(LarkProperties properties, String applicationName, LarkTransport transport) {
        this(properties, applicationName, transport, Clock.systemDefaultZone());
    }

    /**
     * 使用自定义时钟构造飞书告警渠道（便于单元测试固定签名时间戳）。
     *
     * @param properties 飞书机器人配置属性
     * @param applicationName 当前应用名称
     * @param transport 飞书消息传输器
     * @param clock 时钟实例
     */
    public LarkAlarmChannel(LarkProperties properties, String applicationName, LarkTransport transport, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.applicationName = applicationName;
        this.transport = Objects.requireNonNull(transport, "transport");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String getChannelType() {
        return "lark";
    }

    @Override
    public boolean isEnabled(AlarmScene scene, String routeKey) {
        LarkProperties.Properties p = resolveProperties(scene, routeKey);
        return p != null && p.isEnabled() && StringUtils.isNotBlank(p.getWebhookUrl())
                && StringUtils.isNotBlank(p.getSecret());
    }

    @Override
    public void send(AlarmMessage message) {
        if (message == null) {
            return;
        }
        AlarmScene scene = message.getScene() != null ? message.getScene() : AlarmScene.CODE_EXCEPTION;
        LarkProperties.Properties p = resolveProperties(scene, message.getRouteKey());
        if (p == null || !p.isEnabled() || StringUtils.isBlank(p.getWebhookUrl())
                || StringUtils.isBlank(p.getSecret())) {
            return;
        }
        Map<String, Object> payload = message.isStructured()
                ? buildInteractivePayload(p.getSecret(), message)
                : buildPostPayload(p.getSecret(), message);
        transport.send(p.getWebhookUrl(), payload);
    }

    private LarkProperties.Properties resolveProperties(AlarmScene scene, String routeKey) {
        if (AlarmScene.BIZ_RESOURCE == scene) {
            return properties.getBizProperties(routeKey);
        }
        String key = StringUtils.defaultIfBlank(routeKey, applicationName);
        return properties.getCodeProperties(key);
    }

    private Map<String, Object> buildPostPayload(String secret, AlarmMessage message) {
        long timestampSeconds = clock.instant().getEpochSecond();
        List<String> acceptedLines = new ArrayList<>();
        boolean truncated = false;
        if (message.getLines() != null) {
            int noticeBytes = Utf8ContentTruncator.utf8ByteLength(POST_TRUNCATION_NOTICE);
            int maxBodyBytesWhenTruncated = MAX_POST_BYTES - noticeBytes;
            int totalBytes = 0;
            for (String rawLine : message.getLines()) {
                String line = rawLine == null ? "" : rawLine;
                int lineBytes = Utf8ContentTruncator.utf8ByteLength(line);
                if (totalBytes + lineBytes > MAX_POST_BYTES) {
                    int remaining = maxBodyBytesWhenTruncated - totalBytes;
                    if (remaining > 0) {
                        String cut = Utf8ContentTruncator.truncateByUtf8Bytes(line, remaining);
                        if (!cut.isEmpty()) {
                            acceptedLines.add(cut);
                            totalBytes += Utf8ContentTruncator.utf8ByteLength(cut);
                        }
                    } else {
                        trimAcceptedLinesToBudget(acceptedLines, totalBytes, maxBodyBytesWhenTruncated);
                    }
                    truncated = true;
                    break;
                }
                acceptedLines.add(line);
                totalBytes += lineBytes;
            }
        }
        List<List<LarkTag>> content = new ArrayList<>();
        boolean hasNonBlankContent = false;
        for (String line : acceptedLines) {
            if (StringUtils.isNotBlank(line)) {
                hasNonBlankContent = true;
            }
            content.add(List.of(LarkTag.buildText(line)));
        }
        if (truncated) {
            content.add(List.of(LarkTag.buildText(POST_TRUNCATION_NOTICE)));
            hasNonBlankContent = true;
        }
        if (!hasNonBlankContent) {
            content.clear();
            content.add(List.of(LarkTag.buildText(DEFAULT_CONTENT)));
        }
        if (message.isAtAll()) {
            content.add(List.of(LarkTag.buildAtAll()));
        }

        Map<String, Object> detailContent = new HashMap<>();
        detailContent.put("title", StringUtils.defaultIfBlank(message.getTitle(), DEFAULT_TITLE));
        detailContent.put("content", content);

        Map<String, Object> languageMap = new HashMap<>();
        languageMap.put("zh_cn", detailContent);

        Map<String, Object> postMap = new HashMap<>();
        postMap.put("post", languageMap);

        Map<String, Object> params = new HashMap<>();
        params.put("timestamp", timestampSeconds);
        params.put("sign", genSign(secret, timestampSeconds));
        params.put("msg_type", "post");
        params.put("content", postMap);
        return params;
    }

    private void trimAcceptedLinesToBudget(List<String> lines, int currentBytes, int targetBudget) {
        int totalBytes = currentBytes;
        while (totalBytes > targetBudget && !lines.isEmpty()) {
            int lastIdx = lines.size() - 1;
            String last = lines.get(lastIdx);
            int lastBytes = Utf8ContentTruncator.utf8ByteLength(last);
            int overflow = totalBytes - targetBudget;
            if (lastBytes <= overflow) {
                lines.remove(lastIdx);
                totalBytes -= lastBytes;
            } else {
                String trimmed = Utf8ContentTruncator.truncateByUtf8Bytes(last, lastBytes - overflow);
                lines.set(lastIdx, trimmed);
                totalBytes = totalBytes - lastBytes + Utf8ContentTruncator.utf8ByteLength(trimmed);
            }
        }
    }

    private Map<String, Object> buildInteractivePayload(String secret, AlarmMessage message) {
        long timestampSeconds = clock.instant().getEpochSecond();
        Map<String, Object> card = buildInteractiveCard(message);

        Map<String, Object> params = new HashMap<>();
        params.put("timestamp", timestampSeconds);
        params.put("sign", genSign(secret, timestampSeconds));
        params.put("msg_type", "interactive");
        params.put("card", card);
        return params;
    }

    private Map<String, Object> buildInteractiveCard(AlarmMessage message) {
        Map<String, Object> card = new HashMap<>();
        Map<String, Object> config = new HashMap<>();
        config.put("wide_screen_mode", true);
        card.put("config", config);

        Map<String, Object> header = new HashMap<>();
        header.put("template", resolveHeaderTemplate(message.getLevel()));
        Map<String, Object> title = new HashMap<>();
        title.put("tag", "plain_text");
        title.put("content", StringUtils.defaultIfBlank(message.getTitle(), DEFAULT_TITLE));
        header.put("title", title);
        card.put("header", header);

        int maxWithoutAtAll = message.isAtAll() ? MAX_CARD_ELEMENTS - 1 : MAX_CARD_ELEMENTS;
        int cardContentBudget = MAX_CARD_TOTAL_BYTES - Utf8ContentTruncator.utf8ByteLength(CARD_TRUNCATION_NOTICE);
        int[] usedCardBytes = new int[] {0};
        boolean truncated = false;

        List<Map<String, Object>> elements = new ArrayList<>();
        if (message.getOverview() != null && !message.getOverview().isEmpty()) {
            FieldDivResult overviewResult = buildFieldsDiv(message.getOverview(), usedCardBytes, cardContentBudget);
            if (overviewResult.div != null) {
                elements.add(overviewResult.div);
                elements.add(hr());
            }
            if (overviewResult.cardLimitReached) {
                truncated = true;
            }
        }

        if (!truncated && message.getSections() != null) {
            for (AlarmMessage.Section section : message.getSections()) {
                if (section == null) {
                    continue;
                }
                if (elements.size() >= maxWithoutAtAll || usedCardBytes[0] >= cardContentBudget) {
                    truncated = true;
                    break;
                }
                if (StringUtils.isNotBlank(section.getTitle())) {
                    String rawHeading = "**" + section.getTitle() + "**";
                    int remaining = cardContentBudget - usedCardBytes[0];
                    int blockLimit = Math.min(MAX_CARD_BLOCK_BYTES, remaining);
                    String heading = fitCardBlock(rawHeading, blockLimit);
                    int headingBytes = Utf8ContentTruncator.utf8ByteLength(heading);
                    elements.add(buildDivLarkMd(heading));
                    usedCardBytes[0] += headingBytes;
                    if (Utf8ContentTruncator.utf8ByteLength(rawHeading) > remaining) {
                        truncated = true;
                        break;
                    }
                }
                List<String> items = section.getItems();
                if (items != null && !items.isEmpty()) {
                    if (elements.size() >= maxWithoutAtAll || usedCardBytes[0] >= cardContentBudget) {
                        truncated = true;
                        break;
                    }
                    int remaining = cardContentBudget - usedCardBytes[0];
                    int blockLimit = Math.min(MAX_CARD_BLOCK_BYTES, remaining);
                    BlockResult blockResult = buildItemsBlock(items, blockLimit, remaining);
                    if (!blockResult.markdown.isEmpty()) {
                        elements.add(buildDivLarkMd(blockResult.markdown));
                        usedCardBytes[0] += Utf8ContentTruncator.utf8ByteLength(blockResult.markdown);
                    }
                    if (blockResult.cardLimitReached) {
                        truncated = true;
                        break;
                    }
                }
                List<List<AlarmMessage.Field>> fieldRows = section.getFieldRows();
                if (fieldRows != null) {
                    for (List<AlarmMessage.Field> row : fieldRows) {
                        if (row == null || row.isEmpty()) {
                            continue;
                        }
                        if (elements.size() >= maxWithoutAtAll || usedCardBytes[0] >= cardContentBudget) {
                            truncated = true;
                            break;
                        }
                        FieldDivResult rowResult = buildFieldsDiv(row, usedCardBytes, cardContentBudget);
                        if (rowResult.div != null) {
                            elements.add(rowResult.div);
                        }
                        if (rowResult.cardLimitReached) {
                            truncated = true;
                            break;
                        }
                    }
                }
                if (truncated) {
                    break;
                }
            }
        }
        if (!truncated && message.getLines() != null && !message.getLines().isEmpty()) {
            if (elements.size() >= maxWithoutAtAll || usedCardBytes[0] >= cardContentBudget) {
                truncated = true;
            } else {
                int remaining = cardContentBudget - usedCardBytes[0];
                int blockLimit = Math.min(MAX_CARD_BLOCK_BYTES, remaining);
                BlockResult linesResult = buildLinesBlock(message.getLines(), blockLimit, remaining);
                if (!linesResult.markdown.isEmpty()) {
                    elements.add(buildDivLarkMd(linesResult.markdown));
                    usedCardBytes[0] += Utf8ContentTruncator.utf8ByteLength(linesResult.markdown);
                }
                if (linesResult.cardLimitReached) {
                    truncated = true;
                }
            }
        }
        if (truncated) {
            while (elements.size() >= maxWithoutAtAll && !elements.isEmpty()) {
                elements.remove(elements.size() - 1);
            }
            elements.add(buildDivLarkMd(CARD_TRUNCATION_NOTICE));
        }
        if (elements.isEmpty()) {
            elements.add(buildDivLarkMd(DEFAULT_CONTENT));
        }
        if (message.isAtAll()) {
            elements.add(buildDivLarkMd("<at id=all></at>"));
        }
        card.put("elements", elements);
        return card;
    }

    private BlockResult buildItemsBlock(List<String> items, int blockLimit, int cardRemaining) {
        StringBuilder itemsMd = new StringBuilder();
        int blockBytes = 0;
        boolean overflowed = false;
        boolean cardLimitReached = false;
        for (String item : items) {
            String prefix = itemsMd.length() > 0 ? "\n• " : "• ";
            String entry = prefix + (item == null ? "" : item);
            int entryBytes = Utf8ContentTruncator.utf8ByteLength(entry);
            if (blockBytes + entryBytes > blockLimit) {
                cardLimitReached = (blockBytes + entryBytes > cardRemaining);
                overflowed = true;
                int bodyBudget = cardLimitReached
                        ? blockLimit
                        : Math.max(0, blockLimit - Utf8ContentTruncator.utf8ByteLength(CARD_BLOCK_TRUNCATION_NOTICE));
                if (blockBytes < bodyBudget) {
                    String cut = Utf8ContentTruncator.truncateByUtf8Bytes(entry, bodyBudget - blockBytes);
                    itemsMd.append(cut);
                } else if (blockBytes > bodyBudget) {
                    String trimmed = Utf8ContentTruncator.truncateByUtf8Bytes(itemsMd.toString(), bodyBudget);
                    itemsMd.setLength(0);
                    itemsMd.append(trimmed);
                }
                break;
            }
            itemsMd.append(entry);
            blockBytes += entryBytes;
        }
        if (overflowed && !cardLimitReached) {
            itemsMd.append(CARD_BLOCK_TRUNCATION_NOTICE);
        }
        return new BlockResult(itemsMd.toString(), cardLimitReached);
    }

    private BlockResult buildLinesBlock(List<String> lines, int blockLimit, int cardRemaining) {
        StringBuilder linesMd = new StringBuilder();
        int blockBytes = 0;
        boolean overflowed = false;
        boolean cardLimitReached = false;
        for (int i = 0; i < lines.size(); i++) {
            String rawLine = lines.get(i);
            String entry = (i > 0 ? "\n" : "") + (rawLine == null ? "" : rawLine);
            int entryBytes = Utf8ContentTruncator.utf8ByteLength(entry);
            if (blockBytes + entryBytes > blockLimit) {
                cardLimitReached = (blockBytes + entryBytes > cardRemaining);
                overflowed = true;
                int bodyBudget = cardLimitReached
                        ? blockLimit
                        : Math.max(0, blockLimit - Utf8ContentTruncator.utf8ByteLength(CARD_BLOCK_TRUNCATION_NOTICE));
                if (blockBytes < bodyBudget) {
                    String cut = Utf8ContentTruncator.truncateByUtf8Bytes(entry, bodyBudget - blockBytes);
                    linesMd.append(cut);
                } else if (blockBytes > bodyBudget) {
                    String trimmed = Utf8ContentTruncator.truncateByUtf8Bytes(linesMd.toString(), bodyBudget);
                    linesMd.setLength(0);
                    linesMd.append(trimmed);
                }
                break;
            }
            linesMd.append(entry);
            blockBytes += entryBytes;
        }
        if (overflowed && !cardLimitReached) {
            linesMd.append(CARD_BLOCK_TRUNCATION_NOTICE);
        }
        return new BlockResult(linesMd.toString(), cardLimitReached);
    }

    private String fitCardBlock(String content, int blockLimit) {
        if (content == null || Utf8ContentTruncator.utf8ByteLength(content) <= blockLimit) {
            return content;
        }
        int noticeBytes = Utf8ContentTruncator.utf8ByteLength(CARD_BLOCK_TRUNCATION_NOTICE);
        int bodyBudget = Math.max(0, blockLimit - noticeBytes);
        if (bodyBudget == 0) {
            return Utf8ContentTruncator.truncateByUtf8Bytes(content, blockLimit);
        }
        return Utf8ContentTruncator.truncateByUtf8Bytes(content, bodyBudget) + CARD_BLOCK_TRUNCATION_NOTICE;
    }

    private String resolveHeaderTemplate(AlarmLevel level) {
        if (level == null) {
            return "red";
        }
        return switch (level) {
            case INFO -> "turquoise";
            case WARNING -> "orange";
            case CRITICAL -> "red";
        };
    }

    private FieldDivResult buildFieldsDiv(List<AlarmMessage.Field> fields, int[] usedCardBytes, int cardContentBudget) {
        List<Map<String, Object>> larkFields = new ArrayList<>();
        boolean cardLimitReached = false;
        if (fields != null) {
            for (AlarmMessage.Field field : fields) {
                if (field == null) {
                    continue;
                }
                int remaining = cardContentBudget - usedCardBytes[0];
                if (remaining <= 0) {
                    cardLimitReached = true;
                    break;
                }
                String rawContent = "**" + field.getLabel() + "**\n" + field.getValue();
                int rawBytes = Utf8ContentTruncator.utf8ByteLength(rawContent);
                int fieldLimit = Math.min(MAX_CARD_BLOCK_BYTES, remaining);
                String content = fitCardBlock(rawContent, fieldLimit);
                if (content.isEmpty()) {
                    cardLimitReached = true;
                    break;
                }
                Map<String, Object> item = new HashMap<>();
                item.put("is_short", true);
                Map<String, Object> text = new HashMap<>();
                text.put("tag", "lark_md");
                text.put("content", content);
                item.put("text", text);
                larkFields.add(item);
                usedCardBytes[0] += Utf8ContentTruncator.utf8ByteLength(content);
                if (rawBytes > remaining) {
                    cardLimitReached = true;
                    break;
                }
            }
        }
        if (larkFields.isEmpty()) {
            return new FieldDivResult(null, cardLimitReached);
        }
        Map<String, Object> div = new HashMap<>();
        div.put("tag", "div");
        div.put("fields", larkFields);
        return new FieldDivResult(div, cardLimitReached);
    }

    private record BlockResult(String markdown, boolean cardLimitReached) {
    }

    private record FieldDivResult(Map<String, Object> div, boolean cardLimitReached) {
    }

    private Map<String, Object> buildDivLarkMd(String markdown) {
        Map<String, Object> element = new HashMap<>();
        element.put("tag", "div");
        Map<String, Object> text = new HashMap<>();
        text.put("tag", "lark_md");
        text.put("content", markdown);
        element.put("text", text);
        return element;
    }

    private Map<String, Object> hr() {
        Map<String, Object> hr = new HashMap<>();
        hr.put("tag", "hr");
        return hr;
    }

    private String genSign(String secret, long timestampSeconds) {
        try {
            String stringToSign = timestampSeconds + "\n" + secret;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(stringToSign.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signData = mac.doFinal(new byte[] {});
            return new String(Base64.encodeBase64(signData), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AlarmSendException("计算 Lark 机器人签名失败: " + e.getMessage(), e);
        }
    }
}
