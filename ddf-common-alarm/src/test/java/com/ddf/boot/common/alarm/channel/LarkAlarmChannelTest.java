package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.alarm.config.LarkProperties;
import com.ddf.boot.common.alarm.enums.AlarmLevel;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link LarkAlarmChannel} 端到端行为测试：按场景路由、Post 与 Interactive 卡片渲染、级别色卡与元素上限截断。
 */
class LarkAlarmChannelTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

    @Test
    void shouldRenderFlatMessageAsPostWithSignAndAtAll() {
        LarkProperties props = new LarkProperties();
        props.setCodeException(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/code", "sec"));

        List<String> urls = new ArrayList<>();
        List<Map<String, Object>> payloads = new ArrayList<>();
        LarkAlarmChannel channel = new LarkAlarmChannel(props, "app", (url, payload) -> {
            urls.add(url);
            payloads.add(payload);
        }, FIXED_CLOCK);

        channel.send(AlarmMessage.of("代码异常告警", List.of("line1", "line2")));

        assertThat(urls).containsExactly("https://open.larksuite.com/hook/code");
        Map<String, Object> payload = payloads.get(0);
        assertThat(payload.get("msg_type")).isEqualTo("post");
        assertThat(payload.get("timestamp")).isEqualTo(1_700_000_000L);
        assertThat(String.valueOf(payload.get("sign"))).isNotBlank();
        assertThat(String.valueOf(payload.get("content"))).contains("代码异常告警", "line1", "line2", "all");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRenderStructuredMessageAsInteractiveCardWithLevelColorAndElementCap() {
        LarkProperties props = new LarkProperties();
        props.setBizResource(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/biz", "biz-sec"));

        List<String> urls = new ArrayList<>();
        List<Map<String, Object>> payloads = new ArrayList<>();
        LarkAlarmChannel channel = new LarkAlarmChannel(props, "app", (url, payload) -> {
            urls.add(url);
            payloads.add(payload);
        }, FIXED_CLOCK);

        List<AlarmMessage.Section> manySections = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            manySections.add(AlarmMessage.Section.ofFieldRows("表#" + i, List.of(
                    List.of(AlarmMessage.Field.of("字段", "col_" + i), AlarmMessage.Field.of("定义", "VARCHAR(64)"))
            )));
        }

        channel.send(AlarmMessage.builder()
                .title("月分表结构不一致")
                .scene(AlarmScene.BIZ_RESOURCE)
                .level(AlarmLevel.WARNING)
                .overview(List.of(
                        AlarmMessage.Field.of("数据库", "biz"),
                        AlarmMessage.Field.of("差异表数量", "30")))
                .sections(manySections)
                .build());

        assertThat(urls).containsExactly("https://open.larksuite.com/hook/biz");
        Map<String, Object> payload = payloads.get(0);
        assertThat(payload.get("msg_type")).isEqualTo("interactive");

        Map<String, Object> card = (Map<String, Object>) payload.get("card");
        Map<String, Object> header = (Map<String, Object>) card.get("header");
        assertThat(header.get("template")).isEqualTo("orange");

        List<Map<String, Object>> elements = (List<Map<String, Object>>) card.get("elements");
        assertThat(elements.size()).isLessThanOrEqualTo(LarkAlarmChannel.MAX_CARD_ELEMENTS);
        assertThat(String.valueOf(elements)).contains("内容过长已截断");
        assertThat(String.valueOf(elements.get(elements.size() - 1))).contains("<at id=all></at>");
    }

    @Test
    void shouldNotHijackBizResourceWithAppMappingExceptionUnlessMappingCodeSpecified() {
        LarkProperties props = new LarkProperties();
        props.setCodeException(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/code", "sec"));
        props.setBizResource(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/biz", "sec"));
        props.setMappingException(Map.of(
                "order-app", new LarkProperties.Properties(true, "https://open.larksuite.com/hook/app-map", "sec"),
                "biz-map-code", new LarkProperties.Properties(true, "https://open.larksuite.com/hook/biz-map", "sec")
        ));

        List<String> urls = new ArrayList<>();
        LarkAlarmChannel channel = new LarkAlarmChannel(props, "order-app",
                (url, payload) -> urls.add(url), FIXED_CLOCK);

        // 未配置 mappingCode 时路由到 bizResource，不被 mappingException[order-app] 劫持
        channel.send(AlarmMessage.builder()
                .title("分表巡检")
                .scene(AlarmScene.BIZ_RESOURCE)
                .overview(List.of(AlarmMessage.Field.of("数据库", "biz")))
                .build());

        // 显式指定 mappingCode 时复用 mappingException[biz-map-code]
        channel.send(AlarmMessage.builder()
                .title("分表巡检-映射")
                .scene(AlarmScene.BIZ_RESOURCE)
                .routeKey("biz-map-code")
                .overview(List.of(AlarmMessage.Field.of("数据库", "biz")))
                .build());

        // CODE_EXCEPTION 仍默认回退到 applicationName
        channel.send(AlarmMessage.of("应用异常", List.of("err")));

        assertThat(urls).containsExactly(
                "https://open.larksuite.com/hook/biz",
                "https://open.larksuite.com/hook/biz-map",
                "https://open.larksuite.com/hook/app-map"
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldTruncateOversizedPostPayloadAndCardBlocksByUtf8BytesWithoutSplittingSurrogates() {
        LarkProperties props = new LarkProperties();
        props.setCodeException(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/code", "sec"));
        props.setBizResource(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/biz", "sec"));

        List<Map<String, Object>> payloads = new ArrayList<>();
        LarkAlarmChannel channel = new LarkAlarmChannel(props, "app",
                (url, payload) -> payloads.add(payload), FIXED_CLOCK);

        // Post：含代理对 emoji（4 字节）超 16000 字节上限
        String hugeEmojiLine = "\uD83D\uDD25".repeat(4500);
        channel.send(AlarmMessage.of("超大Post", List.of(hugeEmojiLine, "should-be-dropped")));

        Map<String, Object> postContentMap = (Map<String, Object>) payloads.get(0).get("content");
        Map<String, Object> postLang = (Map<String, Object>) ((Map<String, Object>) postContentMap.get("post")).get("zh_cn");
        List<List<com.ddf.boot.common.alarm.model.LarkTag>> postRows =
                (List<List<com.ddf.boot.common.alarm.model.LarkTag>>) postLang.get("content");
        int totalPostTextBytes = 0;
        for (List<com.ddf.boot.common.alarm.model.LarkTag> row : postRows) {
            for (com.ddf.boot.common.alarm.model.LarkTag tag : row) {
                if ("text".equals(tag.getTag()) && tag.getText() != null) {
                    assertNoUnpairedSurrogates(tag.getText());
                    totalPostTextBytes += tag.getText().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                }
            }
        }
        assertThat(totalPostTextBytes).isLessThanOrEqualTo(LarkAlarmChannel.MAX_POST_BYTES);
        assertThat(String.valueOf(postRows)).contains("内容过长已截断").doesNotContain("should-be-dropped");

        // Interactive Card：单块限制 6000 字节（中文 3 字节/字）+ 累计卡片预算 20000 字节
        String hugeChineseItem = "中".repeat(2500); // 7500 bytes > 6000
        String hugeCardLine = "\uD83D\uDD25".repeat(2000); // 8000 bytes > 6000
        channel.send(AlarmMessage.builder()
                .title("超大卡片块")
                .scene(AlarmScene.BIZ_RESOURCE)
                .sections(List.of(AlarmMessage.Section.ofItems("长列表", List.of(hugeChineseItem))))
                .lines(List.of(hugeCardLine))
                .atAll(false)
                .build());

        Map<String, Object> card = (Map<String, Object>) payloads.get(1).get("card");
        List<Map<String, Object>> elements = (List<Map<String, Object>>) card.get("elements");
        assertThat(elements.size()).isLessThanOrEqualTo(LarkAlarmChannel.MAX_CARD_ELEMENTS);
        int totalBlockBytes = 0;
        for (Map<String, Object> element : elements) {
            Map<String, Object> text = (Map<String, Object>) element.get("text");
            if (text != null) {
                String md = String.valueOf(text.get("content"));
                assertNoUnpairedSurrogates(md);
                int bytes = md.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                assertThat(bytes).isLessThanOrEqualTo(LarkAlarmChannel.MAX_CARD_BLOCK_BYTES);
                totalBlockBytes += bytes;
            }
        }
        assertThat(totalBlockBytes).isLessThanOrEqualTo(LarkAlarmChannel.MAX_CARD_TOTAL_BYTES);
        assertThat(String.valueOf(elements)).contains("内容过长已截断");

        // Interactive Card：多段 5000 字节区块累计超出 20000 字节总预算时截断后续区块
        List<AlarmMessage.Section> heavySections = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            heavySections.add(AlarmMessage.Section.ofItems("区块#" + i, List.of("a".repeat(5000))));
        }
        channel.send(AlarmMessage.builder()
                .title("累计超限卡片")
                .scene(AlarmScene.BIZ_RESOURCE)
                .sections(heavySections)
                .atAll(false)
                .build());

        Map<String, Object> heavyCard = (Map<String, Object>) payloads.get(2).get("card");
        List<Map<String, Object>> heavyElements = (List<Map<String, Object>>) heavyCard.get("elements");
        int heavyTotalBytes = 0;
        for (Map<String, Object> element : heavyElements) {
            Map<String, Object> text = (Map<String, Object>) element.get("text");
            if (text != null) {
                String md = String.valueOf(text.get("content"));
                assertNoUnpairedSurrogates(md);
                int bytes = md.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                assertThat(bytes).isLessThanOrEqualTo(LarkAlarmChannel.MAX_CARD_BLOCK_BYTES);
                heavyTotalBytes += bytes;
            }
        }
        assertThat(heavyTotalBytes).isLessThanOrEqualTo(LarkAlarmChannel.MAX_CARD_TOTAL_BYTES);
        assertThat(String.valueOf(heavyElements)).contains("内容过长已截断").doesNotContain("区块#5");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldGuardNullMessageAndFallbackBlankTitleAndContentInBothModes() {
        LarkProperties props = new LarkProperties();
        props.setCodeException(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/code", "sec"));
        props.setBizResource(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/biz", "sec"));

        List<Map<String, Object>> payloads = new ArrayList<>();
        LarkAlarmChannel channel = new LarkAlarmChannel(props, "app",
                (url, payload) -> payloads.add(payload), FIXED_CLOCK);

        channel.send(null);
        assertThat(payloads).isEmpty();

        // Post 空标题与空内容回退
        channel.send(AlarmMessage.of("  ", List.of()));
        Map<String, Object> postContentMap = (Map<String, Object>) payloads.get(0).get("content");
        Map<String, Object> postLang = (Map<String, Object>) ((Map<String, Object>) postContentMap.get("post")).get("zh_cn");
        assertThat(String.valueOf(postLang.get("title"))).isNotBlank();
        assertThat(String.valueOf(postLang.get("content"))).contains("无告警内容");

        // Interactive Card 空标题与空区块内容回退
        channel.send(AlarmMessage.builder()
                .title(" ")
                .scene(AlarmScene.BIZ_RESOURCE)
                .sections(List.of(AlarmMessage.Section.heading("  ")))
                .atAll(false)
                .build());
        Map<String, Object> card = (Map<String, Object>) payloads.get(1).get("card");
        Map<String, Object> header = (Map<String, Object>) card.get("header");
        Map<String, Object> title = (Map<String, Object>) header.get("title");
        assertThat(String.valueOf(title.get("content"))).isNotBlank();
        assertThat(String.valueOf(card.get("elements"))).contains("无告警内容");
    }

    private void assertNoUnpairedSurrogates(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)) {
                assertThat(i + 1).isLessThan(text.length());
                assertThat(Character.isLowSurrogate(text.charAt(i + 1))).isTrue();
                i++;
            } else {
                assertThat(Character.isLowSurrogate(c)).isFalse();
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldIncludeOrOmitAtAllInInteractiveCardAccordingToMessageFlag() {
        LarkProperties props = new LarkProperties();
        props.setBizResource(new LarkProperties.Properties(true, "https://open.larksuite.com/hook/biz", "biz-sec"));

        List<Map<String, Object>> payloads = new ArrayList<>();
        LarkAlarmChannel channel = new LarkAlarmChannel(props, "app", (url, payload) -> payloads.add(payload),
                FIXED_CLOCK);

        channel.send(AlarmMessage.builder()
                .title("需要全员关注")
                .scene(AlarmScene.BIZ_RESOURCE)
                .overview(List.of(AlarmMessage.Field.of("环境", "prod")))
                .atAll(true)
                .build());
        channel.send(AlarmMessage.builder()
                .title("仅记录不提醒全员")
                .scene(AlarmScene.BIZ_RESOURCE)
                .overview(List.of(AlarmMessage.Field.of("环境", "prod")))
                .atAll(false)
                .build());

        Map<String, Object> cardWithAtAll = (Map<String, Object>) payloads.get(0).get("card");
        Map<String, Object> cardWithoutAtAll = (Map<String, Object>) payloads.get(1).get("card");
        assertThat(String.valueOf(cardWithAtAll.get("elements"))).contains("<at id=all></at>");
        assertThat(String.valueOf(cardWithoutAtAll.get("elements"))).doesNotContain("<at id=all></at>");
    }

    @Test
    void shouldReportDisabledWhenPropertiesMissingOrDisabled() {
        LarkProperties props = new LarkProperties();
        props.setCodeException(new LarkProperties.Properties(false, "https://open.larksuite.com/hook/code", "sec"));
        LarkAlarmChannel channel = new LarkAlarmChannel(props, "app", (url, payload) -> {
            throw new AssertionError("禁用渠道不应触发传输");
        }, FIXED_CLOCK);

        assertThat(channel.isEnabled(AlarmScene.CODE_EXCEPTION, null)).isFalse();
        assertThat(channel.isEnabled(AlarmScene.BIZ_RESOURCE, null)).isFalse();
        channel.send(AlarmMessage.of("ignored", List.of("x")));
    }
}
