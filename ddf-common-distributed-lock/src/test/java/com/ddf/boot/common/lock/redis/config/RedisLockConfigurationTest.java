package com.ddf.boot.common.lock.redis.config;

import com.ddf.boot.common.lock.DistributedLock;
import com.ddf.boot.common.lock.config.DistributedLockAutoConfiguration;
import com.ddf.boot.common.lock.redis.impl.RedisDistributedLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link RedisLockConfiguration} 条件装配测试：验证在缺少 Redisson 依赖或 Bean 时干净退让，存在时正常装配。
 */
class RedisLockConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DistributedLockAutoConfiguration.class));

    @Test
    @DisplayName("开启 redis.enable=true 但容器无 RedissonClient Bean 时应干净退让不报错")
    void shouldBackOffCleanlyWhenRedissonClientBeanIsAbsent() {
        contextRunner
                .withPropertyValues("customizer.infra.distributed.lock.redis.enable=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(RedisDistributedLock.BEAN_NAME);
                    assertThat(context).doesNotHaveBean(DistributedLock.class);
                });
    }

    @Test
    @DisplayName("classpath 缺少 RedissonClient 类且开启 redis.enable=true 时应干净退让不报错")
    void shouldBackOffCleanlyWhenRedissonClientClassIsAbsent() {
        contextRunner
                .withClassLoader(new FilteredClassLoader(RedissonClient.class))
                .withPropertyValues("customizer.infra.distributed.lock.redis.enable=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(RedisDistributedLock.BEAN_NAME);
                    assertThat(context).doesNotHaveBean(DistributedLock.class);
                });
    }

    @Test
    @DisplayName("容器存在 RedissonClient 且开启 redis.enable=true 时应注册 RedisDistributedLock")
    void shouldRegisterRedisDistributedLockWhenRedissonClientIsPresent() {
        contextRunner
                .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
                .withPropertyValues("customizer.infra.distributed.lock.redis.enable=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean(RedisDistributedLock.BEAN_NAME);
                    assertThat(context.getBean(RedisDistributedLock.BEAN_NAME))
                            .isInstanceOf(RedisDistributedLock.class);
                });
    }
}
