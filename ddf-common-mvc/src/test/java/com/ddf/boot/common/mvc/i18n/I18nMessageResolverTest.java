package com.ddf.boot.common.mvc.i18n;

import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link I18nMessageResolver} 纯内存行为测试：空参单引号转义还原、缓存防污染、带参不串值及全语种聚合。
 */
class I18nMessageResolverTest {

    @Test
    void shouldFormatEscapedQuotesOnEmptyArgsAndNotPolluteCacheWithDefaultMessage() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("auth.denied", Locale.ENGLISH, "User''s access denied");
        source.addMessage("order.limit", Locale.ENGLISH, "Max {0} items");
        I18nMessageResolver resolver = new I18nMessageResolver(source);

        // 空参 '' 应被还原为单引号 '
        assertThat(resolver.getMessage("auth.denied", null, "fallback", Locale.ENGLISH, true))
                .isEqualTo("User's access denied");
        // 未命中资源时，不把私有 defaultMessage 写入共享缓存
        assertThat(resolver.getMessage("missing.key", null, "caller-A", Locale.ENGLISH, true))
                .isEqualTo("caller-A");
        assertThat(resolver.getMessage("missing.key", null, "caller-B", Locale.ENGLISH, true))
                .isEqualTo("caller-B");
        // 带参文案每次按真实入参渲染，绝不串值
        assertThat(resolver.getMessage("order.limit", new Object[] {3}, "fallback", Locale.ENGLISH, true))
                .isEqualTo("Max 3 items");
        assertThat(resolver.getMessage("order.limit", new Object[] {9}, "fallback", Locale.ENGLISH, true))
                .isEqualTo("Max 9 items");
    }

    @Test
    void shouldAggregateAllSupportedLanguages() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("hello", Locale.SIMPLIFIED_CHINESE, "你好 {0}");
        source.addMessage("hello", Locale.ENGLISH, "Hello {0}");
        I18nMessageResolver resolver = new I18nMessageResolver(source);

        Map<String, String> all = resolver.getAllMessages("hello", new Object[] {"world"}, "default");
        assertThat(all).containsEntry("zh_CN", "你好 world");
        assertThat(all).containsEntry("en", "Hello world");
    }

    @Test
    void shouldFormatDefaultMessageOnCacheMissAndNullMessageSourceWithNullLocale() {
        StaticMessageSource source = new StaticMessageSource();
        I18nMessageResolver resolver = new I18nMessageResolver(source);

        // cached=true 空参未命中返回 defaultMessage 时也应还原双单引号且不污染缓存
        assertThat(resolver.getMessage("missing.escaped", null, "User''s default A", null, true))
                .isEqualTo("User's default A");
        assertThat(resolver.getMessage("missing.escaped", null, "User''s default B", null, true))
                .isEqualTo("User's default B");

        // messageSource == null 且 locale == null 时安全使用 effectiveLocale 格式化 defaultMessage
        I18nMessageResolver nullSourceResolver = new I18nMessageResolver(null);
        assertThat(nullSourceResolver.getMessage("any.code", null, "Can''t access", null, true))
                .isEqualTo("Can't access");
        assertThat(nullSourceResolver.getMessage("any.code", null, null, null, true))
                .isEqualTo("");
    }

    @Test
    void shouldFormatArgsWhenMessageSourceIsNullAndFallbackSafelyOnMalformedPattern() {
        I18nMessageResolver nullSourceResolver = new I18nMessageResolver(null);
        assertThat(nullSourceResolver.getMessage("order.limit", new Object[] {5}, "Max {0} items", Locale.ENGLISH, true))
                .isEqualTo("Max 5 items");
        assertThat(nullSourceResolver.getMessage("bad.default", new Object[] {5}, "Invalid {json} payload",
                Locale.ENGLISH, true))
                .isEqualTo("Invalid {json} payload");
    }

    @Test
    void shouldCatchMalformedMessageSourcePatternAndFallbackToDefaultMessage() {
        StaticMessageSource source = new StaticMessageSource();
        source.setAlwaysUseMessageFormat(true);
        source.addMessage("broken.template", Locale.ENGLISH, "Broken {not_a_number} template");
        I18nMessageResolver resolver = new I18nMessageResolver(source);

        assertThat(resolver.getMessage("broken.template", new Object[] {"x"}, "safe fallback", Locale.ENGLISH, true))
                .isEqualTo("safe fallback");
        assertThat(resolver.getMessage("broken.template", null, "safe fallback empty", Locale.ENGLISH, true))
                .isEqualTo("safe fallback empty");
        assertThat(resolver.getMessage("broken.template", null, "safe fallback uncached", Locale.ENGLISH, false))
                .isEqualTo("safe fallback uncached");
    }

    @Test
    void shouldAvoidDoubleFormattingPreRenderedDefaultMessageOnMissWhileStillFormattingHit() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("known.code", Locale.ENGLISH, "Resolved {0} with {1}");
        I18nMessageResolver resolver = new I18nMessageResolver(source);

        // 未命中且 formatDefaultMessage=false：保留已渲染原文，不触发二次 MessageFormat
        assertThat(resolver.getMessage("unknown.code", new Object[] {"O'Brien {0}", "{\"a\":1}"},
                "User O'Brien {0} detail {\"a\":1}", Locale.ENGLISH, true, false))
                .isEqualTo("User O'Brien {0} detail {\"a\":1}");

        // 命中 MessageSource：依然使用 args 格式化国际化模板
        assertThat(resolver.getMessage("known.code", new Object[] {"A", "{json}"},
                "ignored default", Locale.ENGLISH, true, false))
                .isEqualTo("Resolved A with {json}");
    }
}
