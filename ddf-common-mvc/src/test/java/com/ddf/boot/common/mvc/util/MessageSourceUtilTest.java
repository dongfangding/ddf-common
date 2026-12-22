package com.ddf.boot.common.mvc.util;

import cn.hutool.extra.spring.SpringUtil;
import com.ddf.boot.common.mvc.i18n.I18nMessageResolver;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.support.StaticMessageSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link MessageSourceUtil} 兜底解析器按 {@link MessageSource} 引用缓存测试。
 */
class MessageSourceUtilTest {

    @AfterEach
    void tearDown() {
        resetSpringUtil(null);
    }

    private static void resetSpringUtil(GenericApplicationContext context) {
        SpringUtil springUtil = new SpringUtil();
        springUtil.postProcessBeanFactory(context != null ? context.getBeanFactory() : null);
        springUtil.setApplicationContext(context);
    }

    @Test
    @DisplayName("未注册 I18nMessageResolver Bean 时，应按 MessageSource 引用复用兜底解析器并在引用变更时刷新")
    void shouldCacheFallbackResolverByMessageSourceIdentity() {
        resetSpringUtil(null);

        I18nMessageResolver nullSourceFirst = MessageSourceUtil.currentResolver();
        I18nMessageResolver nullSourceSecond = MessageSourceUtil.currentResolver();
        assertThat(nullSourceSecond).isSameAs(nullSourceFirst);

        GenericApplicationContext ctx1 = new GenericApplicationContext();
        StaticMessageSource ms1 = new StaticMessageSource();
        ms1.addMessage("k1", Locale.ENGLISH, "from-ms1");
        ctx1.registerBean("messageSource", MessageSource.class, () -> ms1);
        ctx1.refresh();
        resetSpringUtil(ctx1);

        I18nMessageResolver ms1First = MessageSourceUtil.currentResolver();
        I18nMessageResolver ms1Second = MessageSourceUtil.currentResolver();
        assertThat(ms1First).isNotSameAs(nullSourceFirst);
        assertThat(ms1Second).isSameAs(ms1First);
        assertThat(MessageSourceUtil.getMessage("k1", null, "default", Locale.ENGLISH)).isEqualTo("from-ms1");

        GenericApplicationContext ctx2 = new GenericApplicationContext();
        StaticMessageSource ms2 = new StaticMessageSource();
        ms2.addMessage("k1", Locale.ENGLISH, "from-ms2");
        ctx2.registerBean("messageSource", MessageSource.class, () -> ms2);
        ctx2.refresh();
        resetSpringUtil(ctx2);

        I18nMessageResolver ms2First = MessageSourceUtil.currentResolver();
        assertThat(ms2First).isNotSameAs(ms1First);
        assertThat(MessageSourceUtil.getMessage("k1", null, "default", Locale.ENGLISH)).isEqualTo("from-ms2");

        ctx1.close();
        ctx2.close();
    }

    @Test
    @DisplayName("容器存在 I18nMessageResolver Bean 时应直接复用该 Bean")
    void shouldPreferRegisteredI18nMessageResolverBean() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("hello", Locale.ENGLISH, "world");
        I18nMessageResolver bean = new I18nMessageResolver(source);

        GenericApplicationContext ctx = new GenericApplicationContext();
        ctx.registerBean(I18nMessageResolver.class, () -> bean);
        ctx.refresh();
        resetSpringUtil(ctx);

        assertThat(MessageSourceUtil.currentResolver()).isSameAs(bean);
        assertThat(MessageSourceUtil.getMessage("hello", null, "fallback", Locale.ENGLISH)).isEqualTo("world");
        ctx.close();
    }
}
