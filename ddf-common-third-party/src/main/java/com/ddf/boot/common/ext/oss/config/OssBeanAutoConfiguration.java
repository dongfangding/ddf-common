package com.ddf.boot.common.ext.oss.config;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyuncs.DefaultAcsClient;
import com.aliyuncs.IAcsClient;
import com.aliyuncs.profile.DefaultProfile;
import com.aliyuncs.profile.IClientProfile;
import com.ddf.boot.common.core.crypto.GlobalCrypto;
import com.ddf.boot.common.ext.oss.helper.OssHelper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * <p>Oss自动注入类</p >
 *
 * @author dongfang.ding
 * @version 1.0
 * @since 2020/11/14 16:22
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({OssProperties.class})
@ConditionalOnProperty(prefix = "customizer.infra.ext.oss", value = "enable", havingValue = "true")
public class OssBeanAutoConfiguration {

    /**
     * 默认注入的Oss Bean的name
     */
    public static final String DEFAULT_OSS_CLIENT_NAME = "defaultOssClient";

    /**
     * 默认注入的IAcsClient Bean的name
     */
    public static final String DEFAULT_ACS_CLIENT_NAME = "defaultAcsClient";

    @Bean(name = DEFAULT_OSS_CLIENT_NAME, destroyMethod = "shutdown")
    @Primary
    @ConditionalOnMissingBean(OSS.class)
    public OSS defaultOssClient(OssProperties ossProperties, ObjectProvider<GlobalCrypto> globalCryptoProvider) {
        ossProperties.decryptSecretsIfNeeded(globalCryptoProvider.getIfAvailable());
        return new OSSClientBuilder().build(ossProperties.getEndpoint(), ossProperties.getAccessKeyId(),
                ossProperties.getAccessKeySecret());
    }

    /**
     * @param ossProperties 参数
     */
    @Bean(name = DEFAULT_ACS_CLIENT_NAME, destroyMethod = "shutdown")
    @Primary
    @ConditionalOnMissingBean(IAcsClient.class)
    public IAcsClient defaultAcsClient(OssProperties ossProperties,
            ObjectProvider<GlobalCrypto> globalCryptoProvider) {
        ossProperties.decryptSecretsIfNeeded(globalCryptoProvider.getIfAvailable());
        DefaultProfile.addEndpoint("", "Sts", ossProperties.getStsEndpoint());
        IClientProfile profile = DefaultProfile.getProfile("", ossProperties.getAccessKeyId(),
                ossProperties.getAccessKeySecret());
        // 用profile构造client
        return new DefaultAcsClient(profile);
    }

    /**
     * @param defaultAcsClient 参数
     * @param defaultOssClient 参数
     * @param ossProperties 参数
     */
    @Bean
    @ConditionalOnMissingBean(OssHelper.class)
    public OssHelper ossHelper(IAcsClient defaultAcsClient, OSS defaultOssClient, OssProperties ossProperties) {
        return new OssHelper(defaultAcsClient, defaultOssClient, ossProperties);
    }
}
