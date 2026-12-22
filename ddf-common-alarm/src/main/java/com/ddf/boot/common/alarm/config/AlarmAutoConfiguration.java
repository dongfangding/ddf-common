package com.ddf.boot.common.alarm.config;

import com.ddf.boot.common.alarm.channel.AlarmChannel;
import com.ddf.boot.common.alarm.channel.AlarmFrequencyControl;
import com.ddf.boot.common.alarm.channel.ChannelQuotaControl;
import com.ddf.boot.common.alarm.channel.DingTalkAlarmChannel;
import com.ddf.boot.common.alarm.channel.LarkAlarmChannel;
import com.ddf.boot.common.alarm.channel.RedisAlarmFrequencyControl;
import com.ddf.boot.common.alarm.channel.RedisChannelQuotaControl;
import com.ddf.boot.common.alarm.dispatcher.AlarmDispatcher;
import com.ddf.boot.common.alarm.notify.CodeExceptionNotify;
import com.ddf.boot.common.alarm.notify.LogErrorNotify;
import com.ddf.boot.common.alarm.notify.TableNotifyImpl;
import com.ddf.boot.common.alarm.rule.tablescan.TableNotify;
import com.ddf.boot.common.alarm.rule.tablescan.TableScan;
import com.ddf.boot.common.alarm.transport.DingTalkTransport;
import com.ddf.boot.common.alarm.transport.LarkTransport;
import com.ddf.boot.common.core.helper.EnvironmentHelper;
import com.ddf.boot.common.redis.helper.RedisTemplateHelper;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 告警模块自动配置入口：显式注册传输适配器、静默窗口、渠道配额、内置渠道、统一告警分发器及三类触发源。
 *
 * @author snowball
 * @version 1.0
 * @since 2024/06/04 14:08
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
        "com.ddf.boot.common.redis.config.RedisCustomizeAutoConfiguration"
})
@Import(AlarmThreadConfig.class)
@EnableConfigurationProperties({
        AlarmProperties.class,
        DingTalkProperties.class,
        ExceptionAlarmProperties.class,
        LarkProperties.class
})
public class AlarmAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(DingTalkTransport.class)
    public DingTalkTransport dingTalkTransport() {
        return DingTalkTransport.defaultTransport();
    }

    @Bean
    @ConditionalOnMissingBean(LarkTransport.class)
    public LarkTransport larkTransport() {
        return LarkTransport.defaultTransport();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    static class RedisFrequencyControlConfiguration {

        @Bean
        @ConditionalOnBean(StringRedisTemplate.class)
        @ConditionalOnMissingBean(AlarmFrequencyControl.class)
        public AlarmFrequencyControl alarmFrequencyControl(StringRedisTemplate stringRedisTemplate,
                EnvironmentHelper environmentHelper) {
            return new RedisAlarmFrequencyControl(stringRedisTemplate, environmentHelper.getApplicationName());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RedisTemplateHelper.class)
    static class RedisChannelQuotaConfiguration {

        @Bean
        @ConditionalOnBean(RedisTemplateHelper.class)
        @ConditionalOnMissingBean(ChannelQuotaControl.class)
        public ChannelQuotaControl channelQuotaControl(RedisTemplateHelper redisTemplateHelper) {
            return new RedisChannelQuotaControl(redisTemplateHelper);
        }
    }

    @Bean
    @ConditionalOnMissingBean(DingTalkAlarmChannel.class)
    public DingTalkAlarmChannel dingTalkAlarmChannel(DingTalkProperties dingTalkProperties,
            EnvironmentHelper environmentHelper, DingTalkTransport dingTalkTransport,
            ObjectProvider<ChannelQuotaControl> channelQuotaControlProvider) {
        return new DingTalkAlarmChannel(dingTalkProperties, environmentHelper.getApplicationName(),
                dingTalkTransport, channelQuotaControlProvider.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(LarkAlarmChannel.class)
    public LarkAlarmChannel larkAlarmChannel(LarkProperties larkProperties,
            EnvironmentHelper environmentHelper, LarkTransport larkTransport) {
        return new LarkAlarmChannel(larkProperties, environmentHelper.getApplicationName(), larkTransport);
    }

    @Bean
    @ConditionalOnMissingBean(AlarmDispatcher.class)
    public AlarmDispatcher alarmDispatcher(List<AlarmChannel> alarmChannels,
            ObjectProvider<AlarmFrequencyControl> alarmFrequencyControlProvider,
            @Qualifier("globalExceptionExecutor") ThreadPoolTaskExecutor globalExceptionExecutor,
            AlarmProperties alarmProperties) {
        return new AlarmDispatcher(alarmChannels, alarmFrequencyControlProvider.getIfAvailable(),
                globalExceptionExecutor, alarmProperties::getSilenceDuration);
    }

    @Bean
    @ConditionalOnMissingBean(CodeExceptionNotify.class)
    public CodeExceptionNotify codeExceptionNotify(ExceptionAlarmProperties exceptionAlarmProperties,
            AlarmDispatcher alarmDispatcher) {
        return new CodeExceptionNotify(exceptionAlarmProperties, alarmDispatcher);
    }

    @Bean
    @ConditionalOnMissingBean(LogErrorNotify.class)
    public LogErrorNotify logErrorNotify(AlarmProperties alarmProperties, AlarmDispatcher alarmDispatcher) {
        return new LogErrorNotify(alarmProperties, alarmDispatcher);
    }

    @Bean
    @ConditionalOnMissingBean(TableNotify.class)
    public TableNotify tableNotify(AlarmDispatcher alarmDispatcher, AlarmProperties alarmProperties) {
        return new TableNotifyImpl(alarmDispatcher, alarmProperties::getBizResourceMappingCode);
    }

    @Bean
    @ConditionalOnMissingBean(TableScan.class)
    @ConditionalOnProperty(prefix = "customizer.infra.alarm.tablescan", name = "enabled", havingValue = "true")
    public TableScan tableScan(Environment environment, Optional<DataSourceProperties> dataSourceProperties,
            Optional<TableNotify> tableNotify, Optional<DataSource> dataSource) {
        return new TableScan(environment, dataSourceProperties, tableNotify, dataSource);
    }
}
