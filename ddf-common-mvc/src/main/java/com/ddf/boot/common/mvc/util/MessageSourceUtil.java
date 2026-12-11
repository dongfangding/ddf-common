package com.ddf.boot.common.mvc.util;

import cn.hutool.cache.CacheUtil;
import cn.hutool.cache.impl.WeakCache;
import com.ddf.boot.common.api.model.common.SupportedLanguage;
import com.ddf.boot.common.api.model.common.request.RequestHeaderEnum;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.core.helper.SpringContextHolder;
import java.text.MessageFormat;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.MessageSource;
import org.springframework.context.NoSuchMessageException;
import org.springframework.lang.Nullable;

/**
 * <p>description</p >
 *
 * @author Snowball
 * @version 1.0
 * @since 2024/12/28 19:38
 */
@Slf4j
public class MessageSourceUtil {

    private final static MessageSource MESSAGE_SOURCE;

    private static final WeakCache<String, String> CACHE = CacheUtil.newWeakCache(TimeUnit.DAYS.toMillis(7));

    static {
        MESSAGE_SOURCE = SpringContextHolder.getBeanWithStatic(MessageSource.class);
        if (Objects.isNull(MESSAGE_SOURCE)) {
            log.warn("MessageSource未配置");
        }
    }

    /**
     * 解析message， 适配当前框架
     *
     * @param code 编码值
     * @param args 方法入参数组
     * @param defaultMessage 默认消息参数
     * @param cached 是否缓存翻译结果
     */
    public static String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            boolean cached) {
        final String appLanguage = WebUtil.getCurrentRequestHeaderIfPresent(RequestHeaderEnum.LANGUAGE.name());
        // 语言标识统一走 SupportedLanguage 解析：zh-hans/zh-hant 历史别名、zh_CN/zh-CN 写法都能落到正确的 bundle
        final Locale locale = SupportedLanguage.resolveLocale(appLanguage, Locale.ENGLISH);
        return getMessage(code, args, defaultMessage, locale, cached);
    }


    /**
     * 解析message
     *
     * @param code 编码值
     * @param args 方法入参数组
     * @param defaultMessage 默认消息参数
     * @param locale locale参数
     * @param cached 是否缓存翻译结果
     */
    public static String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            Locale locale, boolean cached) {
        if (Objects.isNull(MESSAGE_SOURCE)) {
            log.error("MessageSource未配置");
            return "";
        }
        if (!cached) {
            final String message = MESSAGE_SOURCE.getMessage(code, args, defaultMessage, locale);
            return (Objects.isNull(args) || args.length == 0) ? formatEmptyArgsMessage(message, locale) : message;
        }
        String cacheKey = "%s:%s".formatted(locale.toString(), code);
        if (Objects.isNull(args) || args.length == 0) {
            // 单次 get 而非 containsKey + get：WeakCache 的条目可能在两次调用之间被 GC 清理，
            // 分开调用会拿到 null（下方 AbstractExceptionHandler 的兜底就是为掩盖这个竞态而加的）
            final String cachedMessage = CACHE.get(cacheKey);
            if (cachedMessage != null) {
                return cachedMessage;
            }
            // args 为空时 Spring MessageSource 会跳过 MessageFormat（alwaysUseMessageFormat 默认 false，空数组同样跳过），
            // 导致 properties 中 MessageFormat 风格的 '' 转义无法还原为 '，这里手动补一次格式化
            // 仅缓存真正从资源文件命中的文案：defaultMessage 属于调用方私有兜底，写入共享缓存会被其他调用方读到
            // （如 getAllMessages 固定传 ""，异常处理传当次兜底文案，先执行的一方会污染后续调用）
            final String rawMessage;
            try {
                rawMessage = MESSAGE_SOURCE.getMessage(code, null, null, locale);
            } catch (NoSuchMessageException e) {
                return defaultMessage;
            }
            final String formattedMessage = formatEmptyArgsMessage(rawMessage, locale);
            CACHE.put(cacheKey, formattedMessage);
            return formattedMessage;
        }

        // 带参文案与本次入参强相关，不能按 locale:code 缓存：
        // 一旦缓存，后续无参查询会取到上一位调用方参数值渲染出的文案（跨请求串值）
        return MESSAGE_SOURCE.getMessage(code, args, defaultMessage, locale);
    }

    /**
     * 解析message
     *
     * @param code 编码值
     * @param args 方法入参数组
     * @param defaultMessage 默认消息参数
     * @param locale locale参数
     */
    public static String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            Locale locale) {
        return getMessage(code, args, defaultMessage, locale, true);
    }

    /**
     * 空参场景下手动执行 MessageFormat，还原 properties 中 '' 转义
     *
     * @param message 原始消息文本
     * @param locale 当前语言
     */
    private static String formatEmptyArgsMessage(@Nullable String message, Locale locale) {
        if (StringUtils.isBlank(message) || !message.contains("''")) {
            return message;
        }
        try {
            return new MessageFormat(message, locale).format(new Object[0]);
        } catch (Exception e) {
            log.warn("手动格式化空参消息失败，返回原文, message = {}", message, e);
            return message;
        }
    }

    /**
     * 获取一个code的所有语言版本，按语言代码Map入参逐语言格式化
     *
     * @param code 编码值
     * @param args 各语言对应的参数值，key为语言代码
     * @param defaultMessage 默认消息参数
     */
    public static String getAllMessagesJsonForArgs(String code, @Nullable Map<String, String> args,
            @Nullable String defaultMessage) {
        Map<String, String> messages = new HashMap<>();
        for (SupportedLanguage language : SupportedLanguage.values()) {
            // args 缺该语言的取值时走无参路径，避免 new String[]{null} 让 MessageFormat 渲染出字面量 "null"
            final String arg = args == null ? null : args.get(language.getCode());
            final String message = arg == null
                    ? getMessage(code, null, defaultMessage, language.toLocale())
                    : getMessage(code, new Object[] {arg}, defaultMessage, language.toLocale());
            messages.put(language.getCode(), message);
        }
        return JsonUtil.toJson(messages);
    }


    /**
     * 获取一个code的所有语言版本
     *
     * @param code 编码值
     * @param args 方法入参数组
     * @param defaultMessage 默认消息参数
     */
    public static Map<String, String> getAllMessages(String code, @Nullable Object[] args,
            @Nullable String defaultMessage) {
        Map<String, String> messages = new HashMap<>();
        // 统一走 SupportedLanguage 注册表，新增语言包后聚合 API 自动覆盖，避免硬编码清单遗漏
        for (SupportedLanguage language : SupportedLanguage.values()) {
            String message = getMessage(code, args, defaultMessage, language.toLocale(), true);
            messages.put(language.getCode(), message);
        }
        return messages;
    }

    /**
     * 获取一个code的所有语言版本
     *
     * @param code 编码值
     */
    public static Map<String, String> getAllMessages(String code) {
        Map<String, String> messages = new HashMap<>();
        for (SupportedLanguage language : SupportedLanguage.values()) {
            String message = getMessage(code, null, "", language.toLocale(), true);
            messages.put(language.getCode(), message);
        }
        return messages;
    }

    /**
     * 获取一个code的所有语言版本
     *
     * @param code 编码值
     * @param args 方法入参数组
     * @param defaultMessage 默认消息参数
     */
    public static String getAllMessagesJson(String code, @Nullable Object[] args, @Nullable String defaultMessage) {
        Map<String, String> messages = getAllMessages(code, args, defaultMessage);
        return JsonUtil.toJson(messages);
    }

    /**
     * 获取一个code的所有语言版本
     *
     * @param code 编码值
     */
    public static String getAllMessagesJson(String code) {
        return getAllMessagesJson(code, null, "");
    }
}
