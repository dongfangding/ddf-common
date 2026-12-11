package com.ddf.boot.common.rocketmq.config;

import com.ddf.boot.common.rocketmq.domain.process.EnvironmentIsolationProcessor;
import com.ddf.boot.common.rocketmq.producer.RocketProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.List;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQMessageConverter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.messaging.converter.CompositeMessageConverter;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.converter.MessageConverter;

@AutoConfiguration
@EnableConfigurationProperties(RocketEnhanceProperties.class)
public class RocketMQEnhanceAutoConfiguration {

    /**
     * 注入增强的RocketProducer
     */
    @Bean
    public RocketProducer rocketMQEnhanceTemplate(RocketMQTemplate rocketMQTemplate,
            RocketEnhanceProperties rocketEnhanceProperties) {
        return new RocketProducer(rocketMQTemplate, rocketEnhanceProperties);
    }

    /**
     * 解决RocketMQ Jackson不支持Java时间类型配置
     */
    @Bean
    @Primary
    public RocketMQMessageConverter enhanceRocketMQMessageConverter() {
        RocketMQMessageConverter converter = new RocketMQMessageConverter();
        CompositeMessageConverter compositeMessageConverter =
                (CompositeMessageConverter) converter.getMessageConverter();
        List<MessageConverter> messageConverterList = compositeMessageConverter.getConverters();
        for (MessageConverter messageConverter : messageConverterList) {
            if (messageConverter instanceof MappingJackson2MessageConverter jackson2MessageConverter) {
                ObjectMapper objectMapper = jackson2MessageConverter.getObjectMapper();
                objectMapper.registerModules(new JavaTimeModule());
            }
        }
        return converter;
    }


    /**
     * 环境隔离配置
     *
     * @param rocketEnhanceProperties 参数
     */
    @Bean
    @ConditionalOnProperty(name = "rocketmq.enhance.enabledIsolation", havingValue = "true")
    public EnvironmentIsolationProcessor environmentSetup(RocketEnhanceProperties rocketEnhanceProperties) {
        return new EnvironmentIsolationProcessor(rocketEnhanceProperties);
    }

    /**
     * 消费者延迟启动配置：配置了 rocketmq.enhance.delay-start-seconds 时生效。
     * 声明为 static，避免容器为了实例化 BeanPostProcessor 而过早初始化本配置类及其依赖
     *
     * @param rocketEnhanceProperties 参数
     */
    @Bean
    @ConditionalOnProperty(name = "rocketmq.enhance.delay-start-seconds")
    public static RocketMqConsumerDelayConfig rocketMqConsumerDelayConfig(
            RocketEnhanceProperties rocketEnhanceProperties) {
        return new RocketMqConsumerDelayConfig(rocketEnhanceProperties);
    }

}
