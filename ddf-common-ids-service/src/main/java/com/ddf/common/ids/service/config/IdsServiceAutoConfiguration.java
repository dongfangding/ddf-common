package com.ddf.common.ids.service.config;

import com.ddf.common.ids.service.api.IdsApi;
import com.ddf.common.ids.service.api.impl.IdsApiImpl;
import com.ddf.common.ids.service.config.properties.IdsProperties;
import com.ddf.common.ids.service.service.IDGen;
import com.ddf.common.ids.service.service.IdGenRegistry;
import com.ddf.common.ids.service.service.impl.segment.SegmentIDGenImpl;
import com.ddf.common.ids.service.service.impl.segment.dao.IDAllocDao;
import com.ddf.common.ids.service.service.impl.segment.dao.impl.IDAllocDaoImpl;
import com.ddf.common.ids.service.service.impl.snowflake.SnowflakeIDGenImpl;
import com.ddf.common.ids.service.service.impl.snowflake.WorkerIdAssigner;
import com.ddf.common.ids.service.service.impl.snowflake.ZkWorkerIdAssigner;
import java.util.List;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 发号服务自动配置：显式托管 {@link SegmentIDGenImpl} 与 {@link SnowflakeIDGenImpl} 的生命周期，
 * 暴露 {@link WorkerIdAssigner} seam 并消除透传浅壳 {@code SnowflakeService}。
 *
 * @author Snowball
 * @version 1.0
 */
@Slf4j
@AutoConfiguration(afterName = "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@EnableConfigurationProperties(value = {IdsProperties.class})
public class IdsServiceAutoConfiguration {

    private final IdsProperties idsProperties;

    public IdsServiceAutoConfiguration(IdsProperties idsProperties) {
        this.idsProperties = idsProperties;
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = IdsProperties.IDS_PROPERTIES_PREFIX, name = "segment-enable", havingValue = "true")
    public IDAllocDao idAllocDao(DataSource dataSource) {
        return new IDAllocDaoImpl(dataSource);
    }

    @Bean(initMethod = "init", destroyMethod = "destroy")
    @ConditionalOnMissingBean(SegmentIDGenImpl.class)
    @ConditionalOnProperty(prefix = IdsProperties.IDS_PROPERTIES_PREFIX, name = "segment-enable", havingValue = "true")
    public SegmentIDGenImpl segmentIDGen(IDAllocDao idAllocDao) {
        return new SegmentIDGenImpl(idAllocDao, idsProperties);
    }

    @Bean
    @ConditionalOnMissingBean(WorkerIdAssigner.class)
    @ConditionalOnProperty(prefix = IdsProperties.IDS_PROPERTIES_PREFIX, name = "snowflake-enable",
            havingValue = "true")
    public WorkerIdAssigner workerIdAssigner() {
        return new ZkWorkerIdAssigner(idsProperties);
    }

    @Bean(initMethod = "init")
    @ConditionalOnMissingBean(SnowflakeIDGenImpl.class)
    @ConditionalOnProperty(prefix = IdsProperties.IDS_PROPERTIES_PREFIX, name = "snowflake-enable",
            havingValue = "true")
    public SnowflakeIDGenImpl snowflakeIDGen(WorkerIdAssigner workerIdAssigner) {
        return new SnowflakeIDGenImpl(idsProperties, workerIdAssigner);
    }

    @Bean
    @ConditionalOnMissingBean(IdGenRegistry.class)
    public IdGenRegistry idGenRegistry(List<IDGen> idGens) {
        return new IdGenRegistry(idGens);
    }

    @Bean
    @ConditionalOnMissingBean(IdsApi.class)
    public IdsApi idsApi(ObjectProvider<SnowflakeIDGenImpl> snowflakeIDGenProvider, IdGenRegistry idGenRegistry) {
        SnowflakeIDGenImpl snowflakeIDGen = snowflakeIDGenProvider.getIfUnique(() -> {
            List<SnowflakeIDGenImpl> candidates = snowflakeIDGenProvider.orderedStream().toList();
            if (candidates.isEmpty()) {
                return null;
            }
            log.warn("检测到多个 SnowflakeIDGenImpl Bean（共 {} 个）且未指定 @Primary，将回退使用首个候选 Bean: {}",
                    candidates.size(), candidates.get(0).getClass().getName());
            return candidates.get(0);
        });
        return new IdsApiImpl(idsProperties, snowflakeIDGen, idGenRegistry);
    }
}
