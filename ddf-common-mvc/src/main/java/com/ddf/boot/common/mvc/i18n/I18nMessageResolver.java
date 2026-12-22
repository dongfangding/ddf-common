package com.ddf.boot.common.mvc.i18n;

import cn.hutool.cache.CacheUtil;
import cn.hutool.cache.impl.WeakCache;
import com.ddf.boot.common.api.model.common.SupportedLanguage;
import com.ddf.boot.common.api.util.JsonUtil;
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
 * 国际化消息解析器（深模块）：构造注入 {@link MessageSource}，内置实例级弱引用缓存、
 * 空参 {@link MessageFormat} 单引号还原与 {@link SupportedLanguage} 全语种聚合能力，零静态容器依赖。
 *
 * @author snowball
 * @version 1.0
 */
@Slf4j
public class I18nMessageResolver {

    private static final Locale DEFAULT_LOCALE = Locale.ENGLISH;

    @Nullable
    private final MessageSource messageSource;
    private final WeakCache<String, String> cache = CacheUtil.newWeakCache(TimeUnit.DAYS.toMillis(7));

    public I18nMessageResolver(@Nullable MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    /**
     * 解析指定语种文案。
     */
    public String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            Locale locale, boolean cached) {
        return getMessage(code, args, defaultMessage, locale, cached, true);
    }

    /**
     * 解析指定语种文案。
     *
     * @param formatDefaultMessage 未命中 {@link MessageSource} 时是否对 {@code defaultMessage} 执行占位符格式化；
     *                             当 {@code defaultMessage} 已经过格式化时传 {@code false} 以避免二次格式化
     */
    public String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            Locale locale, boolean cached, boolean formatDefaultMessage) {
        Locale effectiveLocale = locale != null ? locale : DEFAULT_LOCALE;
        boolean emptyArgs = Objects.isNull(args) || args.length == 0;
        if (Objects.isNull(messageSource)) {
            log.warn("MessageSource 未配置，返回默认消息, code={}", code);
            return fallbackDefaultMessage(code, defaultMessage, args, effectiveLocale, formatDefaultMessage);
        }
        if (cached && emptyArgs) {
            String cacheKey = "%s:%s".formatted(effectiveLocale.toString(), code);
            String cachedMessage = cache.get(cacheKey);
            if (cachedMessage != null) {
                return cachedMessage;
            }
            try {
                String rawMessage = messageSource.getMessage(code, null, effectiveLocale);
                if (rawMessage == null) {
                    return fallbackDefaultMessage(code, defaultMessage, null, effectiveLocale, formatDefaultMessage);
                }
                String formattedMessage = formatEmptyArgsMessage(rawMessage, effectiveLocale);
                cache.put(cacheKey, formattedMessage);
                return formattedMessage;
            } catch (NoSuchMessageException e) {
                return fallbackDefaultMessage(code, defaultMessage, null, effectiveLocale, formatDefaultMessage);
            } catch (IllegalArgumentException e) {
                log.warn("国际化消息格式化失败，回退默认消息, code={}, locale={}", code, effectiveLocale, e);
                return defaultMessage != null ? defaultMessage : "";
            }
        }
        // 非缓存或带参文案（与当次入参强相关，不写入共享缓存避免跨请求串值）
        try {
            String message = messageSource.getMessage(code, emptyArgs ? null : args, effectiveLocale);
            if (message == null) {
                return fallbackDefaultMessage(code, defaultMessage, args, effectiveLocale, formatDefaultMessage);
            }
            return emptyArgs ? formatEmptyArgsMessage(message, effectiveLocale) : message;
        } catch (NoSuchMessageException e) {
            return fallbackDefaultMessage(code, defaultMessage, args, effectiveLocale, formatDefaultMessage);
        } catch (IllegalArgumentException e) {
            log.warn("国际化消息格式化失败，回退默认消息, code={}, locale={}", code, effectiveLocale, e);
            return defaultMessage != null ? defaultMessage : "";
        }
    }

    /**
     * 解析指定语种文案（默认启用空参缓存）。
     *
     * @param code 国际化消息键
     * @param args 占位符替换参数（可为空）
     * @param defaultMessage 未命中资源文件时的默认回退文案
     * @param locale 目标语种（为空时回退 {@link Locale#ENGLISH}）
     * @return 解析后的文案
     */
    public String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage, Locale locale) {
        return getMessage(code, args, defaultMessage, locale, true);
    }

    /**
     * 解析全部受支持语种的文案并序列化为 JSON 对象（按语种编码传入差异化单参）。
     *
     * @param code 国际化消息键
     * @param args 语种编码到占位符参数的映射（可为空）
     * @param defaultMessage 默认回退文案
     * @return 语种编码为键、解析文案为值的 JSON 字符串
     */
    public String getAllMessagesJsonForArgs(String code, @Nullable Map<String, String> args,
            @Nullable String defaultMessage) {
        Map<String, String> messages = new HashMap<>();
        for (SupportedLanguage language : SupportedLanguage.values()) {
            String arg = args == null ? null : args.get(language.getCode());
            String message = arg == null
                    ? getMessage(code, null, defaultMessage, language.toLocale())
                    : getMessage(code, new Object[] {arg}, defaultMessage, language.toLocale());
            messages.put(language.getCode(), message);
        }
        return JsonUtil.toJson(messages);
    }

    /**
     * 解析全部受支持语种的文案映射（语种编码 → 文案）。
     *
     * @param code 国际化消息键
     * @param args 占位符替换参数（可为空）
     * @param defaultMessage 默认回退文案
     * @return 语种编码到解析文案的映射
     */
    public Map<String, String> getAllMessages(String code, @Nullable Object[] args, @Nullable String defaultMessage) {
        Map<String, String> messages = new HashMap<>();
        for (SupportedLanguage language : SupportedLanguage.values()) {
            messages.put(language.getCode(), getMessage(code, args, defaultMessage, language.toLocale(), true));
        }
        return messages;
    }

    /**
     * 解析全部受支持语种的无参文案映射（默认回退文案为空串）。
     *
     * @param code 国际化消息键
     * @return 语种编码到解析文案的映射
     */
    public Map<String, String> getAllMessages(String code) {
        return getAllMessages(code, null, "");
    }

    /**
     * 解析全部受支持语种的文案并序列化为 JSON 字符串。
     *
     * @param code 国际化消息键
     * @param args 占位符替换参数（可为空）
     * @param defaultMessage 默认回退文案
     * @return 语种编码到解析文案的 JSON 字符串
     */
    public String getAllMessagesJson(String code, @Nullable Object[] args, @Nullable String defaultMessage) {
        return JsonUtil.toJson(getAllMessages(code, args, defaultMessage));
    }

    /**
     * 解析全部受支持语种的无参文案并序列化为 JSON 字符串。
     *
     * @param code 国际化消息键
     * @return 语种编码到解析文案的 JSON 字符串
     */
    public String getAllMessagesJson(String code) {
        return getAllMessagesJson(code, null, "");
    }

    private String fallbackDefaultMessage(String code, @Nullable String defaultMessage, @Nullable Object[] args,
            Locale locale, boolean formatDefaultMessage) {
        if (defaultMessage == null) {
            return "";
        }
        if (!formatDefaultMessage) {
            return defaultMessage;
        }
        if (args != null && args.length > 0) {
            try {
                return new MessageFormat(defaultMessage, locale).format(args);
            } catch (IllegalArgumentException e) {
                log.warn("格式化默认消息失败，返回原文, code={}, message={}", code, defaultMessage, e);
                return defaultMessage;
            }
        }
        return formatEmptyArgsMessage(defaultMessage, locale);
    }

    private String formatEmptyArgsMessage(@Nullable String message, Locale locale) {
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
}
