package com.ddf.boot.common.api.model.common;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.Getter;

/**
 * 系统支持的语言枚举。
 * 新增语种只需在此添加一个枚举值，无需修改其他 Java 代码。
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Getter
public enum SupportedLanguage {

    AR("ar", "Arabic"),
    BN("bn", "Bengali"),
    EN("en", "English"),
    ES("es", "Spanish"),
    FIL("fil", "Filipino"),
    FR("fr", "French"),
    HI("hi", "Hindi"),
    ID("id", "Indonesian"),
    JA("ja", "Japanese"),
    UR("ur", "Urdu"),
    KO("ko", "Korean"),
    PT("pt", "Portuguese"),
    VI("vi", "Vietnamese"),
    // 语言码与 ddf-common-mvc 的 i18n bundle 文件名（messages_zh_CN/messages_zh_HK）对齐；
    // 构造 Locale 时必须走 toLocale() 拆分 language/country，不能用 new Locale(code)
    ZH_HANT("zh_HK", "中文繁体"),
    ZH_HANS("zh_CN", "中文简体"),
    DE("de", "German"),
    RU("ru", "Russian"),
    AM("am", "Amharic"),
    TR("tr", "Turkish"),
    NE("ne", "尼泊尔语"),
    TH("th", "泰语"),
    MS("ms", "马来语"),
    MY("my", "缅甸语"),
    KU("ku", "库尔德语"),
    FA("fa", "波斯语"),
    IT("it", "意大利语"),
    SW("sw", "斯瓦希里语"),
    NL("nl", "荷兰语"),
    PL("pl", "波兰语"),
    RO("ro", "罗马尼亚语"),
    LO("lo", "老挝语"),
    ;

    /**
     * 语言代码，与 ddf-common-mvc 的 i18n bundle 文件名后缀对齐（如 {@code zh_CN}）
     */
    private final String code;

    /**
     * 语言显示名（英文），用于导出场景的列名
     */
    private final String excelColumn;

    SupportedLanguage(String code, String excelColumn) {
        this.code = code;
        this.excelColumn = excelColumn;
    }

    private static final List<String> ALL_CODES = Arrays.stream(values()).map(SupportedLanguage::getCode).toList();

    /**
     * 获取所有语言代码列表
     */
    public static List<String> allCodes() {
        return ALL_CODES;
    }

    /**
     * 获取语言代码 → Excel列名 的映射（保持枚举声明顺序）。返回不可变map，避免每次调用重复构建
     */
    public static Map<String, String> codeToColumnMap() {
        return CODE_TO_COLUMN_MAP;
    }

    private static final Map<String, String> CODE_TO_COLUMN_MAP = buildCodeToColumnMap();

    private static Map<String, String> buildCodeToColumnMap() {
        Map<String, String> map = new LinkedHashMap<>();
        for (SupportedLanguage lang : values()) {
            map.put(lang.getCode(), lang.getExcelColumn());
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * 根据语言代码查找枚举，大小写不敏感，且忽略 '_' 与 '-' 的差异（如 zh-hans、zh_hans、ZH_HANS 均可命中），
     * 未匹配返回 null
     */
    public static SupportedLanguage fromCode(String code) {
        if (code == null) {
            return null;
        }
        final String normalized = code.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        // 兼容历史请求头写法：zh-hans / zh-hant
        if ("zh_hans".equals(normalized)) {
            return ZH_HANS;
        }
        if ("zh_hant".equals(normalized)) {
            return ZH_HANT;
        }
        for (SupportedLanguage lang : values()) {
            if (lang.code.toLowerCase(Locale.ROOT).equals(normalized)) {
                return lang;
            }
        }
        return null;
    }

    /**
     * 转换为与 i18n bundle 文件名对齐的 {@link Locale}。
     * <p>
     * 必须显式拆分 language/country，不能用 {@code new Locale(code)}：单参构造会把整串当作 language 并小写化，
     * {@code new Locale("zh_CN")} 得到的 language 是 {@code zh_cn}、country 为空，
     * MessageSource 只会去查 {@code messages_zh_cn.properties}，在大小写敏感的 classpath（Linux 服务器）下必然未命中，
     * 静默回退根 bundle。
     *
     * @return 与 bundle 文件名一致的 Locale
     */
    public Locale toLocale() {
        final int separatorIndex = code.indexOf('_');
        if (separatorIndex < 0) {
            return new Locale(code);
        }
        return new Locale(code.substring(0, separatorIndex), code.substring(separatorIndex + 1));
    }

    /**
     * 解析请求头等外部传入的语言标识，转换为 Locale。
     * <p>
     * 依次尝试：历史别名（zh-hans / zh-hant）→ 枚举注册表 → BCP-47 标签；均无法识别时返回 defaultLocale。
     *
     * @param rawLanguage 原始语言标识，允许为空、允许使用 '-' 或 '_' 分隔
     * @param defaultLocale 无法识别时的兜底 Locale
     * @return 可用的 Locale
     */
    public static Locale resolveLocale(String rawLanguage, Locale defaultLocale) {
        if (rawLanguage == null || rawLanguage.isBlank()) {
            return defaultLocale;
        }
        final String normalized = rawLanguage.trim();
        if ("zh-hans".equalsIgnoreCase(normalized)) {
            return ZH_HANS.toLocale();
        }
        if ("zh-hant".equalsIgnoreCase(normalized)) {
            return ZH_HANT.toLocale();
        }
        final SupportedLanguage language = fromCode(normalized);
        if (language != null) {
            return language.toLocale();
        }
        final Locale parsed = Locale.forLanguageTag(normalized.replace('_', '-'));
        return parsed.getLanguage().isEmpty() ? defaultLocale : parsed;
    }
}
