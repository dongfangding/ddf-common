package com.ddf.boot.common.governance.config;

import com.ddf.boot.common.governance.mail.DefaultMailService;
import com.ddf.boot.common.governance.mail.MailService;
import com.ddf.boot.common.governance.mail.MultiMailSenderManager;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.mail.MailProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * Governance starter entry point.
 * <p>This starter must remain safe to import with zero mail-specific
 * configuration. Feature-specific beans should be guarded by conditions.
 *
 * @author dongfang.ding
 * @since 2026/3/10
 */
@AutoConfiguration
@EnableConfigurationProperties(GovernanceProperties.class)
@Slf4j
public class GovernanceAutoConfiguration {

    @Bean
    @ConditionalOnClass(MeterRegistry.class)
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnProperty(prefix = "customizer.governance.observability", name = "enabled", havingValue = "true",
            matchIfMissing = true)
    @ConditionalOnMissingBean
    public ThreadPoolMetricsBinder threadPoolMetricsBinder(ApplicationContext applicationContext,
            MeterRegistry meterRegistry, GovernanceProperties governanceProperties) {
        return new ThreadPoolMetricsBinder(applicationContext, meterRegistry, governanceProperties);
    }

    @Bean
    @ConditionalOnClass(JavaMailSender.class)
    @ConditionalOnBean({JavaMailSender.class, MailProperties.class})
    @ConditionalOnProperty(prefix = "customizer.governance.mail", name = "enabled", havingValue = "true",
            matchIfMissing = true)
    @ConditionalOnMissingBean
    public MailService mailService(JavaMailSender javaMailSender, MailProperties mailProperties) {
        return new DefaultMailService(javaMailSender, mailProperties);
    }

    /**
     * 多邮件源管理器：按 app_source 维护独立邮件账号，需在配置中显式开启
     *
     * @param governanceProperties 治理配置
     */
    @Bean
    @ConditionalOnClass(JavaMailSender.class)
    @ConditionalOnProperty(prefix = "customizer.governance.multi-mail", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(MultiMailSenderManager.class)
    public MultiMailSenderManager multiMailSenderManager(GovernanceProperties governanceProperties) {
        // sources 的 key 含点号时必须使用中括号写法，否则会静默绑定为空 map 且启动不报错，
        // 这里在启动阶段就给出告警，避免功能完全失效却无任何痕迹
        if (governanceProperties.getMultiMail().getSources().isEmpty()) {
            log.warn("已开启 customizer.governance.multi-mail.enabled，但未配置任何邮件源"
                    + "（customizer.governance.multi-mail.sources），多邮件功能实际不可用。"
                    + "注意：key 含点号时必须使用中括号写法，如 customizer.governance.multi-mail.sources.[app.web].host");
        }
        return new MultiMailSenderManager(governanceProperties);
    }
}
