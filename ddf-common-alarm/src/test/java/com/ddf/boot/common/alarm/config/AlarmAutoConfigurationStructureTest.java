package com.ddf.boot.common.alarm.config;

import com.ddf.boot.common.alarm.channel.AlarmChannel;
import com.ddf.boot.common.alarm.channel.AlarmFrequencyControl;
import com.ddf.boot.common.alarm.channel.ChannelQuotaControl;
import com.ddf.boot.common.alarm.channel.DingTalkAlarmChannel;
import com.ddf.boot.common.alarm.channel.LarkAlarmChannel;
import com.ddf.boot.common.alarm.channel.RedisAlarmFrequencyControl;
import com.ddf.boot.common.alarm.channel.RedisChannelQuotaControl;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import com.ddf.boot.common.alarm.model.AlarmMessage;
import com.ddf.boot.common.alarm.notify.CodeExceptionNotify;
import com.ddf.boot.common.alarm.notify.LogErrorNotify;
import com.ddf.boot.common.alarm.notify.TableNotifyImpl;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotify;
import com.ddf.boot.common.alarm.rule.tablescan.TableScan;
import com.ddf.boot.common.core.helper.EnvironmentHelper;
import com.ddf.boot.common.redis.config.RedisCustomizeAutoConfiguration;
import java.lang.annotation.Annotation;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

/**
 * alarm 自动配置结构与装配测试。
 *
 * @author Codex
 * @since 2026/03/13
 */
class AlarmAutoConfigurationStructureTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AlarmAutoConfiguration.class))
            .withBean(EnvironmentHelper.class, () -> mock(EnvironmentHelper.class));

    @Test
    @DisplayName("AlarmAutoConfiguration 不再使用 ComponentScan")
    void shouldNotUseComponentScan() {
        assertFalse(AlarmAutoConfiguration.class.isAnnotationPresent(ComponentScan.class));
    }

    @Test
    @DisplayName("alarm 具体类不再依赖扫描式 stereotype 注册")
    void shouldNotUseComponentStereotype() {
        assertNotAnnotatedWithComponent(CodeExceptionNotify.class);
        assertNotAnnotatedWithComponent(LogErrorNotify.class);
        assertNotAnnotatedWithComponent(TableNotifyImpl.class);
        assertNotAnnotatedWithComponent(AlarmDispatcher.class);
        assertNotAnnotatedWithConfiguration(TableScan.class);
    }

    @Test
    @DisplayName("AlarmAutoConfiguration 声明在 Redis 自动配置之后加载")
    void shouldDeclareAfterRedisAutoConfigurations() {
        AutoConfiguration annotation = AlarmAutoConfiguration.class.getAnnotation(AutoConfiguration.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.afterName()).containsExactlyInAnyOrder(
                "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
                "com.ddf.boot.common.redis.config.RedisCustomizeAutoConfiguration"
        );
    }

    @Test
    @DisplayName("与 Redis 自动配置同时加载时能正常装配 Redis 静默窗口与配额控制 Bean")
    void shouldAutoConfigureRedisControlsWhenRedisAutoConfigurationsPresent() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AlarmAutoConfiguration.class,
                        RedisAutoConfiguration.class,
                        RedisCustomizeAutoConfiguration.class))
                .withBean(EnvironmentHelper.class, () -> mock(EnvironmentHelper.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(AlarmDispatcher.class);
                    assertThat(context).hasSingleBean(AlarmFrequencyControl.class);
                    assertThat(context).getBean(AlarmFrequencyControl.class)
                            .isInstanceOf(RedisAlarmFrequencyControl.class);
                    assertThat(context).hasSingleBean(ChannelQuotaControl.class);
                    assertThat(context).getBean(ChannelQuotaControl.class)
                            .isInstanceOf(RedisChannelQuotaControl.class);
                });
    }

    @Test
    @DisplayName("容器存在多个 ThreadPoolTaskExecutor 时按 Qualifier 注入 globalExceptionExecutor")
    void shouldQualifyGlobalExceptionExecutorWhenMultipleExecutorsExist() {
        contextRunner
                .withBean("customTaskExecutor", ThreadPoolTaskExecutor.class, ThreadPoolTaskExecutor::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(AlarmDispatcher.class);
                    assertThat(context.getBeansOfType(ThreadPoolTaskExecutor.class)).hasSize(2);
                });
    }

    @Test
    @DisplayName("即使未引入 Redis，AlarmAutoConfiguration 也能正常装配核心告警分发链路")
    void shouldAutoConfigureCleanlyWithoutRedisBeans() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AlarmDispatcher.class);
            assertThat(context).hasSingleBean(CodeExceptionNotify.class);
            assertThat(context).hasSingleBean(LogErrorNotify.class);
            assertThat(context).hasSingleBean(TableNotify.class);
            assertThat(context).getBeans(AlarmChannel.class).hasSize(2);
            assertThat(context).doesNotHaveBean(AlarmFrequencyControl.class);
            assertThat(context).doesNotHaveBean(ChannelQuotaControl.class);
        });
    }

    @Test
    @DisplayName("globalExceptionExecutor 拒绝策略应丢弃任务而非在调用线程同步执行")
    void shouldUseDropWithWarnRejectionPolicyForGlobalExceptionExecutor() {
        contextRunner.run(context -> {
            ThreadPoolTaskExecutor executor = context.getBean("globalExceptionExecutor", ThreadPoolTaskExecutor.class);
            ThreadPoolExecutor underlying = executor.getThreadPoolExecutor();
            assertThat(underlying.getRejectedExecutionHandler())
                    .isNotInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);

            AtomicBoolean ranInCallerThread = new AtomicBoolean(false);
            underlying.getRejectedExecutionHandler().rejectedExecution(() -> ranInCallerThread.set(true), underlying);
            assertThat(ranInCallerThread).isFalse();
        });
    }

    @Test
    @DisplayName("AlarmProperties.bizResourceMappingCode 应正确绑定")
    void shouldBindBizResourceMappingCodeProperty() {
        contextRunner
                .withPropertyValues("customizer.infra.alarm.biz-resource-mapping-code=dba-tablescan")
                .run(context -> {
                    AlarmProperties properties = context.getBean(AlarmProperties.class);
                    assertThat(properties.getBizResourceMappingCode()).isEqualTo("dba-tablescan");
                    assertThat(context).hasSingleBean(TableNotify.class);
                });
    }

    @Test
    @DisplayName("AlarmThreadConfig 应使用 proxyBeanMethods = false")
    void shouldUseProxyBeanMethodsFalseOnAlarmThreadConfig() {
        Configuration configuration = AlarmThreadConfig.class.getAnnotation(Configuration.class);
        assertThat(configuration).isNotNull();
        assertThat(configuration.proxyBeanMethods()).isFalse();
    }

    @Test
    @DisplayName("类路径缺失 Redis 与 spring-cloud-context 时仍能正常启动装配核心告警链路")
    void shouldStartCleanlyWithoutRedisAndSpringCloudContextClasses() {
        new ApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader(
                        "org.springframework.data.redis",
                        "com.ddf.boot.common.redis",
                        "org.springframework.cloud.context"))
                .withConfiguration(AutoConfigurations.of(AlarmAutoConfiguration.class))
                .withBean(EnvironmentHelper.class, () -> mock(EnvironmentHelper.class))
                .withPropertyValues("customizer.infra.alarm.biz-resource-mapping-code=dba-scan")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AlarmDispatcher.class);
                    assertThat(context).hasSingleBean(DingTalkAlarmChannel.class);
                    assertThat(context).hasSingleBean(LarkAlarmChannel.class);
                    assertThat(context).hasSingleBean(CodeExceptionNotify.class);
                    assertThat(context).hasSingleBean(LogErrorNotify.class);
                    assertThat(context).hasSingleBean(TableNotify.class);
                    assertThat(context).doesNotHaveBean(AlarmFrequencyControl.class);
                    assertThat(context).doesNotHaveBean(ChannelQuotaControl.class);
                    assertThat(context.getBean(AlarmProperties.class).getBizResourceMappingCode())
                            .isEqualTo("dba-scan");
                });
    }

    @Test
    @DisplayName("自定义默认 Bean 时应通过 @ConditionalOnMissingBean 自动退让，且额外自定义 AlarmChannel 不影响内置渠道")
    void shouldBackOffDefaultBeansWhenUserProvidesCustomBeans() {
        ThreadPoolTaskExecutor customExecutor = new ThreadPoolTaskExecutor();
        DingTalkAlarmChannel customDingTalk = mock(DingTalkAlarmChannel.class);
        LarkAlarmChannel customLark = mock(LarkAlarmChannel.class);
        CodeExceptionNotify customCodeNotify = mock(CodeExceptionNotify.class);
        LogErrorNotify customLogNotify = mock(LogErrorNotify.class);
        TableScan customTableScan = mock(TableScan.class);

        contextRunner
                .withPropertyValues("customizer.infra.alarm.tablescan.enabled=true")
                .withBean("globalExceptionExecutor", ThreadPoolTaskExecutor.class, () -> customExecutor)
                .withBean("myDingTalk", DingTalkAlarmChannel.class, () -> customDingTalk)
                .withBean("myLark", LarkAlarmChannel.class, () -> customLark)
                .withBean("myCodeNotify", CodeExceptionNotify.class, () -> customCodeNotify)
                .withBean("myLogNotify", LogErrorNotify.class, () -> customLogNotify)
                .withBean("myTableScan", TableScan.class, () -> customTableScan)
                .run(context -> {
                    assertThat(context.getBean("globalExceptionExecutor")).isSameAs(customExecutor);
                    assertThat(context.getBean(DingTalkAlarmChannel.class)).isSameAs(customDingTalk);
                    assertThat(context.getBean(LarkAlarmChannel.class)).isSameAs(customLark);
                    assertThat(context.getBean(CodeExceptionNotify.class)).isSameAs(customCodeNotify);
                    assertThat(context.getBean(LogErrorNotify.class)).isSameAs(customLogNotify);
                    assertThat(context.getBean(TableScan.class)).isSameAs(customTableScan);
                });

        // 注册第三方自定义 AlarmChannel 不应关闭内置 DingTalk/Lark 渠道
        contextRunner
                .withBean("wecomChannel", AlarmChannel.class, () -> new AlarmChannel() {
                    @Override
                    public String getChannelType() {
                        return "wecom";
                    }

                    @Override
                    public boolean isEnabled(AlarmScene scene, String routeKey) {
                        return false;
                    }

                    @Override
                    public void send(AlarmMessage message) {
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(DingTalkAlarmChannel.class);
                    assertThat(context).hasSingleBean(LarkAlarmChannel.class);
                    assertThat(context.getBeansOfType(AlarmChannel.class)).hasSize(3);
                });
    }

    private void assertNotAnnotatedWithComponent(Class<?> type) {
        for (Annotation annotation : type.getAnnotations()) {
            assertFalse(annotation.annotationType().equals(Component.class),
                    () -> type.getName() + " 不应继续使用 @Component");
        }
    }

    private void assertNotAnnotatedWithConfiguration(Class<?> type) {
        for (Annotation annotation : type.getAnnotations()) {
            assertFalse(annotation.annotationType().equals(Configuration.class),
                    () -> type.getName() + " 不应继续使用 @Configuration");
        }
    }
}
