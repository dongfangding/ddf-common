package com.ddf.boot.common.api.model.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SupportedLanguage 测试类
 */
class SupportedLanguageTest {

    @Test
    @DisplayName("toLocale 必须拆分 language/country，否则 new Locale(\"zh_CN\") 匹配不到中文 bundle")
    void toLocaleShouldSplitLanguageAndCountry() {
        final Locale simplified = SupportedLanguage.ZH_HANS.toLocale();

        assertThat(simplified.getLanguage()).isEqualTo("zh");
        assertThat(simplified.getCountry()).isEqualTo("CN");
        // toString 决定了 Spring 会去查哪个 bundle 文件，必须是 messages_zh_CN
        assertThat(simplified.toString()).isEqualTo("zh_CN");

        final Locale traditional = SupportedLanguage.ZH_HANT.toLocale();
        assertThat(traditional.getLanguage()).isEqualTo("zh");
        assertThat(traditional.getCountry()).isEqualTo("HK");
        assertThat(traditional.toString()).isEqualTo("zh_HK");
    }

    @Test
    @DisplayName("toLocale 对纯语言码返回不带 country 的 Locale")
    void toLocaleShouldReturnLanguageOnlyLocale() {
        assertThat(SupportedLanguage.EN.toLocale().toString()).isEqualTo("en");
        assertThat(SupportedLanguage.FIL.toLocale().toString()).isEqualTo("fil");
    }

    @Test
    @DisplayName("fromCode 应兼容大小写与 '-' / '_' 差异，并识别 zh-hans / zh-hant 历史别名")
    void fromCodeShouldNormalizeAndSupportLegacyAliases() {
        assertThat(SupportedLanguage.fromCode("en")).isEqualTo(SupportedLanguage.EN);
        assertThat(SupportedLanguage.fromCode("EN")).isEqualTo(SupportedLanguage.EN);
        assertThat(SupportedLanguage.fromCode("zh-hans")).isEqualTo(SupportedLanguage.ZH_HANS);
        assertThat(SupportedLanguage.fromCode("ZH_HANS")).isEqualTo(SupportedLanguage.ZH_HANS);
        assertThat(SupportedLanguage.fromCode("zh-hant")).isEqualTo(SupportedLanguage.ZH_HANT);
        assertThat(SupportedLanguage.fromCode("zh_CN")).isEqualTo(SupportedLanguage.ZH_HANS);
        assertThat(SupportedLanguage.fromCode("zh-HK")).isEqualTo(SupportedLanguage.ZH_HANT);
        assertThat(SupportedLanguage.fromCode("unknown")).isNull();
        assertThat(SupportedLanguage.fromCode(null)).isNull();
    }

    @Test
    @DisplayName("resolveLocale 应把历史写法映射到正确的 bundle Locale")
    void resolveLocaleShouldMapLegacyHeaders() {
        assertThat(SupportedLanguage.resolveLocale("zh-hans", Locale.ENGLISH).toString()).isEqualTo("zh_CN");
        assertThat(SupportedLanguage.resolveLocale("zh-hant", Locale.ENGLISH).toString()).isEqualTo("zh_HK");
        assertThat(SupportedLanguage.resolveLocale("zh-CN", Locale.ENGLISH).toString()).isEqualTo("zh_CN");
        assertThat(SupportedLanguage.resolveLocale("zh_CN", Locale.ENGLISH).toString()).isEqualTo("zh_CN");
        assertThat(SupportedLanguage.resolveLocale("en", Locale.ENGLISH).toString()).isEqualTo("en");
    }

    @Test
    @DisplayName("resolveLocale 在空值或无法识别时返回兜底 Locale")
    void resolveLocaleShouldFallback() {
        assertThat(SupportedLanguage.resolveLocale(null, Locale.ENGLISH)).isEqualTo(Locale.ENGLISH);
        assertThat(SupportedLanguage.resolveLocale("  ", Locale.ENGLISH)).isEqualTo(Locale.ENGLISH);
        assertThat(SupportedLanguage.resolveLocale("!!invalid!!", Locale.ENGLISH)).isEqualTo(Locale.ENGLISH);
    }

    @Test
    @DisplayName("语言显示名应为语言名而非国名，且拼写正确")
    void displayNamesShouldBeLanguageNames() {
        assertThat(SupportedLanguage.BN.getExcelColumn()).isEqualTo("Bengali");
        assertThat(SupportedLanguage.VI.getExcelColumn()).isEqualTo("Vietnamese");
    }
}
