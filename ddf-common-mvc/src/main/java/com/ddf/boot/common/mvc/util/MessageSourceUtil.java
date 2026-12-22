package com.ddf.boot.common.mvc.util;

import com.ddf.boot.common.api.model.common.SupportedLanguage;
import com.ddf.boot.common.api.model.common.request.RequestHeaderEnum;
import com.ddf.boot.common.core.helper.SpringContextHolder;
import com.ddf.boot.common.mvc.i18n.I18nMessageResolver;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.MessageSource;
import org.springframework.lang.Nullable;

/**
 * 国际化消息静态便捷入口：不再在类加载期冻结 {@link MessageSource}，按需动态委托容器内
 * {@link I18nMessageResolver}，并修正语言请求头读取为 {@link RequestHeaderEnum#LANGUAGE#getName()}。
 *
 * @author Snowball
 * @version 1.0
 * @since 2024/12/28 19:38
 */
public final class MessageSourceUtil {

    private static volatile FallbackEntry fallbackEntry;

    private MessageSourceUtil() {
    }

    public static String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            boolean cached) {
        final String appLanguage = WebUtil.getCurrentRequestHeaderIfPresent(RequestHeaderEnum.LANGUAGE.getName());
        final Locale locale = SupportedLanguage.resolveLocale(appLanguage, Locale.ENGLISH);
        return getMessage(code, args, defaultMessage, locale, cached);
    }

    public static String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            Locale locale, boolean cached) {
        return currentResolver().getMessage(code, args, defaultMessage, locale, cached);
    }

    public static String getMessage(String code, @Nullable Object[] args, @Nullable String defaultMessage,
            Locale locale) {
        return currentResolver().getMessage(code, args, defaultMessage, locale, true);
    }

    public static String getAllMessagesJsonForArgs(String code, @Nullable Map<String, String> args,
            @Nullable String defaultMessage) {
        return currentResolver().getAllMessagesJsonForArgs(code, args, defaultMessage);
    }

    public static Map<String, String> getAllMessages(String code, @Nullable Object[] args,
            @Nullable String defaultMessage) {
        return currentResolver().getAllMessages(code, args, defaultMessage);
    }

    public static Map<String, String> getAllMessages(String code) {
        return currentResolver().getAllMessages(code);
    }

    public static String getAllMessagesJson(String code, @Nullable Object[] args, @Nullable String defaultMessage) {
        return currentResolver().getAllMessagesJson(code, args, defaultMessage);
    }

    public static String getAllMessagesJson(String code) {
        return currentResolver().getAllMessagesJson(code);
    }

    static I18nMessageResolver currentResolver() {
        I18nMessageResolver resolver = SpringContextHolder.getBeanWithStatic(I18nMessageResolver.class);
        if (resolver != null) {
            return resolver;
        }
        MessageSource messageSource = SpringContextHolder.getBeanWithStatic(MessageSource.class);
        FallbackEntry cached = fallbackEntry;
        if (cached != null && cached.messageSource() == messageSource) {
            return cached.resolver();
        }
        I18nMessageResolver created = new I18nMessageResolver(messageSource);
        fallbackEntry = new FallbackEntry(messageSource, created);
        return created;
    }

    private record FallbackEntry(@Nullable MessageSource messageSource, I18nMessageResolver resolver) {
    }
}
