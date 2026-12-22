package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.alarm.config.DingTalkProperties;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.exception.AlarmSendException;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.api.util.JsonUtil;
import com.dingtalk.api.request.OapiRobotSendRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link DingTalkAlarmChannel} 端到端行为测试：按场景路由、加签、Markdown 渲染与截断、每日配额控制。
 */
class DingTalkAlarmChannelTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC);

    @Test
    void shouldRouteBySceneAndMappingCodeAndSignDeterministically() {
        DingTalkProperties props = new DingTalkProperties();
        props.setCodeException(robot(true, "code-token", "code-secret"));
        props.setBizResource(robot(true, "biz-token", "biz-secret"));
        props.setMappingException(Map.of("special-app", robot(true, "special-token", "special-secret")));

        List<String> urls = new ArrayList<>();
        List<OapiRobotSendRequest> requests = new ArrayList<>();
        DingTalkAlarmChannel channel = new DingTalkAlarmChannel(props, "order-app", (url, req) -> {
            urls.add(url);
            requests.add(req);
        }, (quotaKey, limit) -> true, FIXED_CLOCK);

        assertThat(channel.isEnabled(AlarmScene.CODE_EXCEPTION, null)).isTrue();
        assertThat(channel.isEnabled(AlarmScene.BIZ_RESOURCE, null)).isTrue();

        channel.send(AlarmMessage.of("异常告警", List.of("第一行", "第二行")));
        channel.send(AlarmMessage.builder()
                .title("分表巡检")
                .scene(AlarmScene.BIZ_RESOURCE)
                .overview(List.of(AlarmMessage.Field.of("数据库", "biz")))
                .sections(List.of(AlarmMessage.Section.ofItems("缺失表", List.of("t_202609"))))
                .build());
        channel.send(AlarmMessage.builder()
                .title("专属路由")
                .routeKey("special-app")
                .lines(List.of("routed"))
                .build());

        assertThat(urls).hasSize(3);
        assertThat(urls.get(0)).contains("access_token=code-token").contains("timestamp=1700000000000").contains("sign=");
        assertThat(urls.get(1)).contains("access_token=biz-token");
        assertThat(urls.get(2)).contains("access_token=special-token");

        assertThat(requests.get(0).getMsgtype()).isEqualTo("markdown");
        assertThat(markdownText(requests.get(0))).isEqualTo("第一行\n第二行");
        assertThat(requests.get(0).getAt()).contains("\"isAtAll\":true");

        assertThat(markdownText(requests.get(1)))
                .contains("# 分表巡检", "## 概览", ">数据库: biz", "### 缺失表", "* t_202609");
    }

    @Test
    void shouldNotHijackBizResourceWithAppMappingExceptionUnlessMappingCodeSpecified() {
        DingTalkProperties props = new DingTalkProperties();
        props.setCodeException(robot(true, "code-token", "code-secret"));
        props.setBizResource(robot(true, "biz-token", "biz-secret"));
        props.setMappingException(Map.of(
                "order-app", robot(true, "app-mapping-token", "app-mapping-secret"),
                "table-inspect", robot(true, "table-mapping-token", "table-mapping-secret")
        ));

        List<String> urls = new ArrayList<>();
        DingTalkAlarmChannel channel = new DingTalkAlarmChannel(props, "order-app",
                (url, req) -> urls.add(url), null, FIXED_CLOCK);

        // 未配置 mappingCode 时，BIZ_RESOURCE 不应被 mappingException[applicationName] 劫持，应路由到 bizResource
        assertThat(channel.isEnabled(AlarmScene.BIZ_RESOURCE, null)).isTrue();
        channel.send(AlarmMessage.builder()
                .title("默认业务资源告警")
                .scene(AlarmScene.BIZ_RESOURCE)
                .lines(List.of("biz-default"))
                .build());

        // 显式指定 mappingCode（routeKey）时，BIZ_RESOURCE 复用 mappingException[mappingCode]
        assertThat(channel.isEnabled(AlarmScene.BIZ_RESOURCE, "table-inspect")).isTrue();
        channel.send(AlarmMessage.builder()
                .title("指定映射编码的业务资源告警")
                .scene(AlarmScene.BIZ_RESOURCE)
                .routeKey("table-inspect")
                .lines(List.of("biz-mapped"))
                .build());

        // CODE_EXCEPTION 未指定 routeKey 时仍按 applicationName 回退命中 mappingException[applicationName]
        channel.send(AlarmMessage.of("应用代码异常", List.of("code-err")));

        assertThat(urls).hasSize(3);
        assertThat(urls.get(0)).contains("access_token=biz-token");
        assertThat(urls.get(1)).contains("access_token=table-mapping-token");
        assertThat(urls.get(2)).contains("access_token=app-mapping-token");
    }

    @Test
    void shouldEnforceDailyQuotaPerSceneAndTokenAndThrowOnExhaustion() {
        DingTalkProperties props = new DingTalkProperties();
        props.setDailyLimit(1);
        props.setCodeException(robot(true, "code-token", "code-secret"));
        props.setBizResource(robot(true, "biz-token", "biz-secret"));
        props.setMappingException(Map.of("other-app", robot(true, "other-code-token", "other-secret")));

        Map<String, AtomicInteger> usedByKey = new HashMap<>();
        List<String> observedQuotaKeys = new ArrayList<>();
        ChannelQuotaControl quota = (quotaKey, limit) -> {
            observedQuotaKeys.add(quotaKey);
            return usedByKey.computeIfAbsent(quotaKey, k -> new AtomicInteger()).incrementAndGet() <= limit;
        };

        List<String> sentTitles = new ArrayList<>();
        DingTalkAlarmChannel channel = new DingTalkAlarmChannel(props, "app",
                (url, req) -> sentTitles.add(markdownTitle(req)), quota, FIXED_CLOCK);

        channel.send(AlarmMessage.of("异常#1", List.of("a")));
        assertThatThrownBy(() -> channel.send(AlarmMessage.of("异常#2", List.of("b"))))
                .isInstanceOf(AlarmSendException.class)
                .hasMessageContaining("今日发送次数已达到上限");

        // 同场景不同机器人 token 拥有独立配额键，不互相饿死
        channel.send(AlarmMessage.builder()
                .title("其他应用异常#1")
                .routeKey("other-app")
                .lines(List.of("ok"))
                .build());

        // BIZ_RESOURCE 配额独立，不受 CODE_EXCEPTION 耗尽影响
        channel.send(AlarmMessage.builder()
                .title("分表#1")
                .scene(AlarmScene.BIZ_RESOURCE)
                .lines(List.of("ok"))
                .build());

        assertThat(sentTitles).containsExactly("异常#1", "其他应用异常#1", "分表#1");
        assertThat(observedQuotaKeys).allSatisfy(key -> assertThat(key).doesNotContain("code-token", "other-code-token", "biz-token"));
        assertThat(observedQuotaKeys.get(0)).startsWith("dingtalk:CODE_EXCEPTION:");
        assertThat(observedQuotaKeys.get(2)).startsWith("dingtalk:CODE_EXCEPTION:")
                .isNotEqualTo(observedQuotaKeys.get(0));
        assertThat(observedQuotaKeys.get(3)).startsWith("dingtalk:BIZ_RESOURCE:");
    }

    @Test
    void shouldFailOpenWhenQuotaControlThrowsUnexpectedExceptionButPropagateAlarmSendException() {
        DingTalkProperties props = new DingTalkProperties();
        props.setDailyLimit(10);
        props.setCodeException(robot(true, "code-token", "code-secret"));

        List<String> sentTitles = new ArrayList<>();
        DingTalkAlarmChannel failOpenChannel = new DingTalkAlarmChannel(props, "app",
                (url, req) -> sentTitles.add(markdownTitle(req)),
                (quotaKey, limit) -> {
                    throw new IllegalStateException("redis timeout");
                }, FIXED_CLOCK);

        failOpenChannel.send(AlarmMessage.of("Redis异常仍放行", List.of("ok")));
        assertThat(sentTitles).containsExactly("Redis异常仍放行");

        DingTalkAlarmChannel alarmExChannel = new DingTalkAlarmChannel(props, "app",
                (url, req) -> sentTitles.add(markdownTitle(req)),
                (quotaKey, limit) -> {
                    throw new AlarmSendException("自定义配额阻断");
                }, FIXED_CLOCK);

        assertThatThrownBy(() -> alarmExChannel.send(AlarmMessage.of("应透传异常", List.of("x"))))
                .isInstanceOf(AlarmSendException.class)
                .hasMessageContaining("自定义配额阻断");
    }

    @Test
    void shouldTruncateOversizedMarkdownSafelyByUtf8BytesWithoutSplittingSurrogates() {
        DingTalkProperties props = new DingTalkProperties();
        props.setCodeException(robot(true, "t", "s"));

        List<OapiRobotSendRequest> captured = new ArrayList<>();
        DingTalkAlarmChannel channel = new DingTalkAlarmChannel(props, "app",
                (url, req) -> captured.add(req), null, FIXED_CLOCK);

        // 中文每字 3 字节：6000 个中文字符 = 18000 字节 > 16000 字节上限
        String hugeChineseLine = "告".repeat(6000);
        channel.send(AlarmMessage.of("超大中文消息", List.of(hugeChineseLine)));

        // 含代理对 emoji（4 字节）：确保截断边界不产生孤立代理字符
        String hugeEmojiLine = "\uD83D\uDD25".repeat(4500);
        channel.send(AlarmMessage.of("超大Emoji消息", List.of(hugeEmojiLine)));

        assertThat(captured).hasSize(2);
        for (OapiRobotSendRequest req : captured) {
            String text = markdownText(req);
            assertThat(text).contains("内容过长已截断");
            assertThat(text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                    .isLessThanOrEqualTo(DingTalkAlarmChannel.MAX_MARKDOWN_BYTES);
            assertNoUnpairedSurrogates(text);
        }
    }

    @Test
    void shouldAppendTruncationNoticeAndBreakInnerLoopsAtByteBoundary() {
        DingTalkProperties props = new DingTalkProperties();
        props.setBizResource(robot(true, "t", "s"));

        List<OapiRobotSendRequest> captured = new ArrayList<>();
        DingTalkAlarmChannel channel = new DingTalkAlarmChannel(props, "app",
                (url, req) -> captured.add(req), null, FIXED_CLOCK);

        // 标题 + 第一段 item 恰好把字节数推到 MAX_MARKDOWN_BYTES，第二段被跳过时也必须追加截断提示
        String title = "边界测试";
        String prefix = "# " + title + ": \n* ";
        String suffix = " \n";
        int usedBytes = (prefix + suffix).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        int exactItemLen = DingTalkAlarmChannel.MAX_MARKDOWN_BYTES - usedBytes;
        AlarmMessage message = AlarmMessage.builder()
                .title(title)
                .scene(AlarmScene.BIZ_RESOURCE)
                .sections(List.of(
                        AlarmMessage.Section.ofItems(null, List.of("a".repeat(exactItemLen), "inner-item-skipped")),
                        AlarmMessage.Section.ofItems("被跳过的区块", List.of("skipped-item"))
                ))
                .build();

        channel.send(message);

        // 内层 fieldRows 超过字节预算时也应提前终止并追加截断提示
        List<List<AlarmMessage.Field>> manyRows = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            manyRows.add(List.of(
                    AlarmMessage.Field.of("字段", "col_" + i),
                    AlarmMessage.Field.of("定义", "VARCHAR(255)_" + "x".repeat(40))));
        }
        channel.send(AlarmMessage.builder()
                .title("大量字段行")
                .scene(AlarmScene.BIZ_RESOURCE)
                .sections(List.of(AlarmMessage.Section.ofFieldRows("字段清单", manyRows)))
                .build());

        assertThat(captured).hasSize(2);
        String boundaryText = markdownText(captured.get(0));
        assertThat(boundaryText).contains("内容过长已截断");
        assertThat(boundaryText).doesNotContain("inner-item-skipped", "被跳过的区块");
        assertThat(boundaryText.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(DingTalkAlarmChannel.MAX_MARKDOWN_BYTES);

        String rowsText = markdownText(captured.get(1));
        assertThat(rowsText).contains("内容过长已截断");
        assertThat(rowsText).doesNotContain("col_499");
        assertThat(rowsText.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(DingTalkAlarmChannel.MAX_MARKDOWN_BYTES);
    }

    @Test
    void shouldGuardNullMessageAndFallbackBlankTitleAndContent() {
        DingTalkProperties props = new DingTalkProperties();
        props.setCodeException(robot(true, "t", "s"));

        List<OapiRobotSendRequest> captured = new ArrayList<>();
        DingTalkAlarmChannel channel = new DingTalkAlarmChannel(props, "app",
                (url, req) -> captured.add(req), null, FIXED_CLOCK);

        channel.send(null);
        assertThat(captured).isEmpty();

        channel.send(AlarmMessage.of("   ", List.of()));
        assertThat(captured).hasSize(1);
        assertThat(markdownTitle(captured.get(0))).isNotBlank();
        assertThat(markdownText(captured.get(0))).isNotBlank();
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

    private String markdownText(OapiRobotSendRequest req) {
        return String.valueOf(JsonUtil.toBean(req.getMarkdown(), Map.class).get("text"));
    }

    private String markdownTitle(OapiRobotSendRequest req) {
        return String.valueOf(JsonUtil.toBean(req.getMarkdown(), Map.class).get("title"));
    }

    private DingTalkProperties.Properties robot(boolean enabled, String token, String secret) {
        DingTalkProperties.Properties p = new DingTalkProperties.Properties();
        p.setEnabled(enabled);
        p.setAccessToken(token);
        p.setSecret(secret);
        return p;
    }
}
