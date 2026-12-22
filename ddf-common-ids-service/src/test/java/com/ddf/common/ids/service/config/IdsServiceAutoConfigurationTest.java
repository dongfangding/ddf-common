package com.ddf.common.ids.service.config;

import com.ddf.common.ids.service.api.IdsApi;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.service.IdGenRegistry;
import com.ddf.common.ids.service.service.impl.segment.SegmentIDGenImpl;
import com.ddf.common.ids.service.service.impl.segment.dao.IDAllocDao;
import com.ddf.common.ids.service.service.impl.snowflake.SnowflakeIDGenImpl;
import com.ddf.common.ids.service.service.impl.snowflake.WorkerIdAssigner;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link IdsServiceAutoConfiguration} 条件装配与多雪花 Bean 容错测试。
 */
class IdsServiceAutoConfigurationTest {

    @Test
    void shouldRespectConditionalOnMissingBeanForCustomOverrides() {
        IDAllocDao customDao = mock(IDAllocDao.class);
        SegmentIDGenImpl customSegment = mock(SegmentIDGenImpl.class);
        SnowflakeIDGenImpl customSnowflake = mock(SnowflakeIDGenImpl.class);
        IdGenRegistry customRegistry = new IdGenRegistry(List.of());
        IdsApi customApi = mock(IdsApi.class);

        new ApplicationContextRunner()
                .withBean("customDao", IDAllocDao.class, () -> customDao)
                .withBean("customSegment", SegmentIDGenImpl.class, () -> customSegment)
                .withBean("customSnowflake", SnowflakeIDGenImpl.class, () -> customSnowflake)
                .withBean("customRegistry", IdGenRegistry.class, () -> customRegistry)
                .withBean("customApi", IdsApi.class, () -> customApi)
                .withConfiguration(AutoConfigurations.of(IdsServiceAutoConfiguration.class))
                .withPropertyValues(
                        "customizer.infra.ids.segment-enable=true",
                        "customizer.infra.ids.snowflake-enable=true")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(IDAllocDao.class)).isSameAs(customDao);
                    assertThat(ctx.getBean(SegmentIDGenImpl.class)).isSameAs(customSegment);
                    assertThat(ctx.getBean(SnowflakeIDGenImpl.class)).isSameAs(customSnowflake);
                    assertThat(ctx.getBean(IdGenRegistry.class)).isSameAs(customRegistry);
                    assertThat(ctx.getBean(IdsApi.class)).isSameAs(customApi);
                });
    }

    @Test
    void shouldDeclareAutoConfigurationAfterDataSourceAndActivateOnKebabCaseProperties() {
        AutoConfiguration autoConfig = IdsServiceAutoConfiguration.class.getAnnotation(AutoConfiguration.class);
        assertThat(autoConfig).isNotNull();
        assertThat(autoConfig.afterName()).contains("org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration");

        // 默认不开启两个开关时，不创建 SegmentIDGenImpl 与 SnowflakeIDGenImpl
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(IdsServiceAutoConfiguration.class))
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).doesNotHaveBean(SegmentIDGenImpl.class);
                    assertThat(ctx).doesNotHaveBean(SnowflakeIDGenImpl.class);
                    assertThat(ctx).hasSingleBean(IdsApi.class);
                });

        // 使用规范 kebab-case 配置开启两个模式时，自动装配并初始化成功
        IDAllocDao dao = mock(IDAllocDao.class);
        when(dao.getAllTags()).thenReturn(List.of("order"));
        WorkerIdAssigner assigner = () -> 9L;
        new ApplicationContextRunner()
                .withBean(IDAllocDao.class, () -> dao)
                .withBean(WorkerIdAssigner.class, () -> assigner)
                .withConfiguration(AutoConfigurations.of(IdsServiceAutoConfiguration.class))
                .withPropertyValues(
                        "customizer.infra.ids.segment-enable=true",
                        "customizer.infra.ids.snowflake-enable=true",
                        "customizer.infra.ids.begin-timestamp=1600000000000")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).hasSingleBean(SegmentIDGenImpl.class);
                    assertThat(ctx).hasSingleBean(SnowflakeIDGenImpl.class);
                    assertThat(ctx.getBean(SegmentIDGenImpl.class).supports("order")).isTrue();
                    assertThat(ctx.getBean(SnowflakeIDGenImpl.class).getWorkerId()).isEqualTo(9L);
                    assertThat(ctx.getBean(IdsApi.class).getSnowflakeId()).isNotBlank();
                });
    }

    @Test
    void idsApiShouldNotFailWhenMultipleSnowflakeBeansExistWithoutPrimary() {
        new ApplicationContextRunner()
                .withUserConfiguration(MultipleSnowflakeConfig.class)
                .withConfiguration(AutoConfigurations.of(IdsServiceAutoConfiguration.class))
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBeansOfType(SnowflakeIDGenImpl.class)).hasSize(2);
                    assertThat(ctx).hasSingleBean(IdsApi.class);
                    IdsApi api = ctx.getBean(IdsApi.class);
                    assertThat(api.getSnowflakeId()).isNotBlank();
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class MultipleSnowflakeConfig {

        @Bean(initMethod = "init")
        SnowflakeIDGenImpl snowflakeA() {
            IdsProperties props = new IdsProperties();
            props.setBeginTimestamp(1_600_000_000_000L);
            return new SnowflakeIDGenImpl(props, () -> 1L,
                    Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC));
        }

        @Bean(initMethod = "init")
        SnowflakeIDGenImpl snowflakeB() {
            IdsProperties props = new IdsProperties();
            props.setBeginTimestamp(1_600_000_000_000L);
            return new SnowflakeIDGenImpl(props, () -> 2L,
                    Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC));
        }
    }
}
