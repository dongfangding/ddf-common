package com.ddf.boot.common.alarm.config;

import com.ddf.boot.common.core.helper.ThreadBuilderHelper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * <p>description</p >
 *
 * @author snowball
 * @version 1.0
 * @since 2024/06/06 10:40
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
public class AlarmThreadConfig {

    /**
     * 异步处理异常告警线程池（队列满时直接丢弃并记录 warn 日志，避免阻塞业务/日志主线程）
     */
    @Bean
    @ConditionalOnMissingBean(name = "globalExceptionExecutor")
    public ThreadPoolTaskExecutor globalExceptionExecutor() {
        return ThreadBuilderHelper.buildThreadExecutor(
                "global-exception-alarm-executor",
                600,
                1000,
                ThreadBuilderHelper.getDefaultCorePoolSize(),
                ThreadBuilderHelper.getDefaultMaxPoolSize(),
                (runnable, executor) -> log.warn(
                        "异步告警线程池队列已满，丢弃本次告警任务, poolSize={}, activeCount={}, queueSize={}",
                        executor.getPoolSize(), executor.getActiveCount(), executor.getQueue().size()),
                false);
    }

}
