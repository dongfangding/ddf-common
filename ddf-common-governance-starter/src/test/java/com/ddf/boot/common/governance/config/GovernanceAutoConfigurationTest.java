package com.ddf.boot.common.governance.config;

import com.ddf.boot.common.governance.mail.MailService;
import com.ddf.boot.common.governance.mail.MultiMailSenderManager;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.mail.MailProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import static org.assertj.core.api.Assertions.assertThat;

class GovernanceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner().withConfiguration(
            AutoConfigurations.of(GovernanceAutoConfiguration.class)).withUserConfiguration(
            MailSupportConfiguration.class);

    @Test
    void shouldCreateMailServiceWhenMailDependenciesExist() {
        contextRunner.run(context -> assertThat(context).hasSingleBean(MailService.class));
    }

    @Test
    void shouldNotCreateMailServiceWhenMailFeatureDisabled() {
        contextRunner.withPropertyValues("customizer.governance.mail.enabled=false").run(
                context -> assertThat(context).doesNotHaveBean(MailService.class));
    }

    @Test
    void shouldNotCreateMultiMailSenderManagerByDefault() {
        // multi-mail 默认关闭，不应创建管理器
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(MultiMailSenderManager.class));
    }

    @Test
    void shouldCreateMultiMailSenderManagerWhenEnabled() {
        contextRunner.withPropertyValues("customizer.governance.multi-mail.enabled=true",
                        // 含点号的 app_source 需要中括号写法才能正确绑定
                        "customizer.governance.multi-mail.sources.[app.web].host=smtp.example.com",
                        "customizer.governance.multi-mail.sources.[app.web].username=app@example.com",
                        "customizer.governance.multi-mail.sources.[app.web].password=secret",
                        "customizer.governance.multi-mail.sources.[app.web].properties.from=app@example.com").run(
                context -> {
                    assertThat(context).hasSingleBean(MultiMailSenderManager.class);
                    MultiMailSenderManager manager = context.getBean(MultiMailSenderManager.class);
                    // 配置正确绑定：含点号的 app_source 通过中括号写法进入 sources
                    assertThat(manager.getSender("app.web")).isNotNull();
                    assertThat(manager.getFrom("app.web")).isEqualTo("app@example.com");
                    // 未配置的 app_source 返回 null，不抛异常
                    assertThat(manager.getSender("not.configured")).isNull();
                    assertThat(manager.getSender(null)).isNull();
                });
    }

    @Test
    void shouldBackOffMultiMailSenderManagerWhenCustomBeanPresent() {
        contextRunner.withUserConfiguration(MultiMailCustomConfiguration.class).withPropertyValues(
                "customizer.governance.multi-mail.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(MultiMailSenderManager.class);
            assertThat(context.getBean(MultiMailSenderManager.class)).isInstanceOf(
                    MultiMailCustomConfiguration.CustomMultiMailSenderManager.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class MailSupportConfiguration {

        @Bean
        JavaMailSender javaMailSender() {
            return new JavaMailSenderImpl();
        }

        @Bean
        MailProperties mailProperties() {
            return new MailProperties();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MultiMailCustomConfiguration {

        @Bean
        MultiMailSenderManager customMultiMailSenderManager() {
            return new CustomMultiMailSenderManager();
        }

        static class CustomMultiMailSenderManager extends MultiMailSenderManager {

            CustomMultiMailSenderManager() {
                super(new GovernanceProperties());
            }
        }
    }
}
