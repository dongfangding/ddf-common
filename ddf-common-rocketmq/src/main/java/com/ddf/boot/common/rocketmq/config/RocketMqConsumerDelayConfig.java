package com.ddf.boot.common.rocketmq.config;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * RocketMQ 消费者延迟启动配置。
 * <p>
 * 解决应用启动时 CPU 高负载导致 Consumer 拉取消息超时或处理缓慢的问题。
 * 原理：通过 BeanPostProcessor 代理 ListenerContainer，拦截首次 start() 调用，
 * 直到延迟时间到达后才真正启动 Consumer。
 * 仅当配置了 rocketmq.enhance.delay-start-seconds 且大于 0 时生效。
 * </p>
 *
 * @author Snowball
 * @since 2026/12/11
 */
@Slf4j
@RequiredArgsConstructor
public class RocketMqConsumerDelayConfig implements BeanPostProcessor, ApplicationListener<ApplicationReadyEvent>,
        DisposableBean {

    /**
     * 消费者启动失败后的最大重试次数（不含首次尝试）
     */
    private static final int MAX_START_RETRY = 3;

    /**
     * 重试基础间隔（毫秒），按重试次数递增
     */
    private static final long RETRY_DELAY_MILLIS = 5000L;

    private final RocketEnhanceProperties rocketEnhanceProperties;

    /**
     * 存放被拦截的真实 Container 对象。写（BeanPostProcessor 线程）读（调度线程）可能并发，使用 CopyOnWriteArrayList
     */
    private final List<DefaultRocketMQListenerContainer> delayedContainers = new CopyOnWriteArrayList<>();

    /**
     * 标记是否已经通过延迟任务启动过
     */
    private final AtomicBoolean isStarted = new AtomicBoolean(false);

    /**
     * 调度器，非 Spring 管理的独立实例，destroy 时需要自行关闭。仅在需要延迟启动时才创建。
     */
    private volatile ThreadPoolTaskScheduler scheduler;

    /**
     * 拦截所有的 RocketMQ 消费者容器 (DefaultRocketMQListenerContainer)，并返回一个代理对象，从而控制其启动时机。
     *
     * @param bean bean 实例
     * @param beanName bean 名称
     */
    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof DefaultRocketMQListenerContainer) {
            DefaultRocketMQListenerContainer container = (DefaultRocketMQListenerContainer) bean;

            // 没配置延迟启动（delayStartSeconds <= 0）则原样返回，保持默认行为
            int delaySeconds = rocketEnhanceProperties.getDelayStartSeconds();
            if (delaySeconds <= 0) {
                return bean;
            }

            log.info("Proxying RocketMQ container [{}] for delayed startup ({}s)", beanName, delaySeconds);

            // 保存真实对象的引用，以便稍后启动
            delayedContainers.add(container);

            // 创建代理：Spring 容器最终拿到的是代理对象，当 Spring 试图启动它时会被拦截器拦截
            ProxyFactory factory = new ProxyFactory(bean);
            factory.setProxyTargetClass(true);
            factory.addAdvice((org.aopalliance.intercept.MethodInterceptor) invocation -> {
                Method method = invocation.getMethod();
                // 拦截 start 方法
                if ("start".equals(method.getName()) && method.getParameterCount() == 0) {
                    if (!isStarted.get()) {
                        // 只有在延迟时间未到（isStarted=false）时拦截，阻止真实 start() 执行
                        log.info("Intercepted start() for container [{}]. Waiting for delay...", beanName);
                        return null;
                    }
                }
                // 其他方法（或延迟时间已过），正常放行
                return invocation.proceed();
            });
            return factory.getProxy();
        }
        return bean;
    }

    /**
     * 应用就绪后调度延时任务，到点手动启动被拦截的消费者容器。
     * 即使当前没有容器也照常调度：空列表迭代是无害的，而延迟启动窗口内动态注册的容器
     * 依赖这一次调度把 isStarted 翻转为 true，否则它们的 start() 会被永远拦截
     *
     * @param event 应用就绪事件
     */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        int delaySeconds = rocketEnhanceProperties.getDelayStartSeconds();
        if (delaySeconds <= 0) {
            return;
        }

        log.info("Application ready. Scheduling RocketMQ consumers startup in {} seconds...", delaySeconds);

        final ThreadPoolTaskScheduler taskScheduler = ensureScheduler();
        taskScheduler.schedule(() -> {
            log.info("Time's up! Starting {} RocketMQ consumers...", delayedContainers.size());
            // 先放行：此后 Spring 若再次调用 start() 将不再被拦截
            isStarted.set(true);
            try {
                startWithRetry(delayedContainers);
            } finally {
                // 无论成功与否都关闭调度器，避免线程残留
                taskScheduler.shutdown();
            }
        }, Instant.now().plusSeconds(delaySeconds));
    }

    /**
     * 启动容器并对失败者做有限次退避重试。
     * <p>
     * 启动失败若只记录日志，该消费组会永久静默死亡（原生 start() 已被代理拦截，isStarted 已置 true，
     * 不会再有第二次启动机会），消息持续堆积却没有任何可见信号。因此这里做有限次重试，
     * 最终仍失败时明确告警。
     * <p>
     * 每轮循环都检查中断标记：应用关闭时 destroy() 会中断本线程，
     * 若不检查就会在正在关闭的上下文上启动容器，且这些容器不会再被 stop。
     *
     * @param containers 待启动的容器
     */
    private void startWithRetry(List<DefaultRocketMQListenerContainer> containers) {
        List<DefaultRocketMQListenerContainer> remaining = new ArrayList<>(containers);
        for (int attempt = 0; attempt <= MAX_START_RETRY && !remaining.isEmpty(); attempt++) {
            if (Thread.currentThread().isInterrupted()) {
                log.info("应用正在关闭，取消剩余 RocketMQ 消费者启动");
                return;
            }
            final List<DefaultRocketMQListenerContainer> failed = new ArrayList<>();
            for (DefaultRocketMQListenerContainer container : remaining) {
                if (Thread.currentThread().isInterrupted()) {
                    log.info("应用正在关闭，取消剩余 RocketMQ 消费者启动");
                    return;
                }
                try {
                    // 这里持有的是真实对象(非代理)，直接调用其 start() 即可启动
                    if (!container.isRunning()) {
                        container.start();
                        log.info("RocketMQ consumer [{}] started.", consumerGroup(container));
                    }
                } catch (Exception e) {
                    // getConsumer() 在 start 失败时可能为 null，NPE 会中断后续容器的启动，这里做判空
                    log.error("Failed to start RocketMQ consumer [{}]", consumerGroup(container), e);
                    failed.add(container);
                }
            }
            remaining = failed;
            if (!remaining.isEmpty() && attempt < MAX_START_RETRY) {
                final long delay = RETRY_DELAY_MILLIS * (attempt + 1);
                log.warn("{} 个 RocketMQ 消费者启动失败，{}ms 后重试（第 {} 次）", remaining.size(), delay, attempt + 1);
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.info("应用正在关闭，终止 RocketMQ 消费者启动重试");
                    return;
                }
            }
        }
        if (!remaining.isEmpty()) {
            log.error("RocketMQ 消费者启动最终失败（已重试 {} 次），以下消费组将停止工作，消息会持续堆积：{}",
                    MAX_START_RETRY,
                    remaining.stream().map(this::consumerGroup).toList());
        }
    }

    /**
     * 应用在延迟时间到达前关闭时，取消尚未执行的延迟任务，防止对已销毁的容器调用 start()
     */
    @Override
    public void destroy() {
        final ThreadPoolTaskScheduler taskScheduler = this.scheduler;
        if (taskScheduler != null) {
            // 默认 waitForTasksToCompleteOnShutdown=false，shutdown() 内部即 shutdownNow()，
            // 会取消尚未执行的延迟任务并中断正在执行的任务
            taskScheduler.shutdown();
        }
    }

    /**
     * 按需创建调度器，避免 delayStartSeconds <= 0 时也占用线程。
     */
    private ThreadPoolTaskScheduler ensureScheduler() {
        if (scheduler == null) {
            synchronized (this) {
                if (scheduler == null) {
                    final ThreadPoolTaskScheduler newScheduler = new ThreadPoolTaskScheduler();
                    newScheduler.setThreadNamePrefix("rocketmq-delay-start-");
                    // daemon 线程，避免应用在延迟时间到达前关闭时，非 daemon 的工作线程阻塞 JVM 退出
                    newScheduler.setDaemon(true);
                    newScheduler.initialize();
                    scheduler = newScheduler;
                }
            }
        }
        return scheduler;
    }

    private String consumerGroup(DefaultRocketMQListenerContainer container) {
        return container.getConsumer() != null ? container.getConsumer().getConsumerGroup() : "unknown";
    }
}
