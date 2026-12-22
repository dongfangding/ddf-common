package com.ddf.common.captcha.config;


import com.anji.captcha.model.common.CaptchaTypeEnum;
import com.anji.captcha.model.common.Const;
import com.anji.captcha.service.CaptchaCacheService;
import com.anji.captcha.service.CaptchaService;
import com.anji.captcha.service.impl.CaptchaServiceFactory;
import com.anji.captcha.util.Base64Utils;
import com.anji.captcha.util.ImageUtils;
import com.anji.captcha.util.StringUtils;
import com.ddf.common.captcha.properties.AjCaptchaProperties;
import com.ddf.common.captcha.properties.CaptchaProperties;
import com.ddf.common.captcha.properties.DefaultAjCaptchaProperties;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.lang.Nullable;
import org.springframework.util.FileCopyUtils;

/**
 * AJ-Captcha 核心 {@link CaptchaService} 装配配置：负责加载滑块/点选底图资源并初始化主/辅验证码服务实例。
 *
 * @author Snowball
 * @version 1.0
 */
@Configuration
@Slf4j
public class AjCaptchaServiceAutoConfiguration {


    private static final AtomicBoolean baseMapInitialized = new AtomicBoolean(false);

    public AjCaptchaServiceAutoConfiguration() {
    }

    /**
     * 注入默认bean以支持想要的默认验证码类型
     *
     * @param prop 配置属性
     * @param captchaPropertiesProvider 模块统一验证码配置提供者，在初始化 CaptchaService 前显式合并避免 @PostConstruct 时序竞争
     * @param captchaCacheServiceProvider 缓存桥接提供者，确保初始化 CaptchaService 前已完成缓存 SPI 注册
     */
    @Bean
    @Primary
    @ConditionalOnMissingBean
    public CaptchaService captchaService(AjCaptchaProperties prop,
            ObjectProvider<CaptchaProperties> captchaPropertiesProvider,
            ObjectProvider<CaptchaCacheService> captchaCacheServiceProvider) {
        AjCaptchaProperties effectiveProp = resolveProperties(prop,
                captchaPropertiesProvider != null ? captchaPropertiesProvider.getIfAvailable() : null);
        return createCaptchaService(effectiveProp, null, captchaCacheServiceProvider);
    }

    /**
     * 另一个非默认的验证码类型也注册上去，因验证码类型已固定，目前没有采用动态注册
     *
     * @param prop 配置属性
     * @param captchaPropertiesProvider 模块统一验证码配置提供者，在初始化 CaptchaService 前显式合并避免 @PostConstruct 时序竞争
     * @param captchaCacheServiceProvider 缓存桥接提供者，确保初始化 CaptchaService 前已完成缓存 SPI 注册
     */
    @Bean
    @ConditionalOnMissingBean(name = "otherCaptchaService")
    public CaptchaService otherCaptchaService(AjCaptchaProperties prop,
            ObjectProvider<CaptchaProperties> captchaPropertiesProvider,
            ObjectProvider<CaptchaCacheService> captchaCacheServiceProvider) {
        AjCaptchaProperties effectiveProp = resolveProperties(prop,
                captchaPropertiesProvider != null ? captchaPropertiesProvider.getIfAvailable() : null);
        CaptchaTypeEnum otherType = Objects.equals(CaptchaTypeEnum.CLICKWORD, effectiveProp.getType()) ?
                CaptchaTypeEnum.BLOCKPUZZLE : CaptchaTypeEnum.CLICKWORD;
        return createCaptchaService(effectiveProp, otherType, captchaCacheServiceProvider);
    }

    /**
     * 合并 {@link AjCaptchaProperties} 与 {@link CaptchaProperties}，始终以当前模块 {@code customizer.infra.captcha}
     * 规则为主，不依赖 {@code @PostConstruct} 反向修改 Bean 状态。
     */
    static AjCaptchaProperties resolveProperties(AjCaptchaProperties base,
            @Nullable CaptchaProperties captchaProperties) {
        if (captchaProperties == null) {
            return base;
        }
        AjCaptchaProperties merged = new AjCaptchaProperties();
        DefaultAjCaptchaProperties aj = captchaProperties.getAj();
        if (aj != null) {
            if (aj.getType() != null) {
                merged.setType(aj.getType());
            }
            if (aj.getJigsaw() != null) {
                merged.setJigsaw(aj.getJigsaw());
            }
            if (aj.getPicClick() != null) {
                merged.setPicClick(aj.getPicClick());
            }
            if (aj.getWaterMark() != null) {
                merged.setWaterMark(aj.getWaterMark());
            }
            if (aj.getWaterFont() != null) {
                merged.setWaterFont(aj.getWaterFont());
            }
            if (aj.getFontType() != null) {
                merged.setFontType(aj.getFontType());
            }
            if (aj.getSlipOffset() != null) {
                merged.setSlipOffset(aj.getSlipOffset());
            }
            if (aj.getAesStatus() != null) {
                merged.setAesStatus(aj.getAesStatus());
            }
            if (aj.getInterferenceOptions() != null) {
                merged.setInterferenceOptions(aj.getInterferenceOptions());
            }
            if (aj.getCacheNumber() != null) {
                merged.setCacheNumber(aj.getCacheNumber());
            }
            if (aj.getTimingClear() != null) {
                merged.setTimingClear(aj.getTimingClear());
            }
            merged.setHistoryDataClearEnable(aj.isHistoryDataClearEnable());
            merged.setReqFrequencyLimitEnable(aj.isReqFrequencyLimitEnable());
            merged.setReqGetLockLimit(aj.getReqGetLockLimit());
            merged.setReqGetLockSeconds(aj.getReqGetLockSeconds());
            merged.setReqGetMinuteLimit(aj.getReqGetMinuteLimit());
            merged.setReqCheckMinuteLimit(aj.getReqCheckMinuteLimit());
            merged.setReqVerifyMinuteLimit(aj.getReqVerifyMinuteLimit());
        } else if (base != null) {
            return base;
        }
        if (captchaProperties.getCacheType() != null) {
            merged.setCacheType(captchaProperties.getCacheType());
        } else if (base != null && base.getCacheType() != null) {
            merged.setCacheType(base.getCacheType());
        }
        return merged;
    }

    private CaptchaService createCaptchaService(AjCaptchaProperties prop, CaptchaTypeEnum overrideType,
            ObjectProvider<CaptchaCacheService> captchaCacheServiceProvider) {
        Properties config = buildProperties(prop);
        if ((StringUtils.isNotBlank(prop.getJigsaw()) && prop.getJigsaw().startsWith("classpath:")) || (
                StringUtils.isNotBlank(prop.getPicClick()) && prop.getPicClick().startsWith("classpath:"))) {
            config.put("captcha.init.original", "true");
            if (baseMapInitialized.compareAndSet(false, true)) {
                initializeBaseMap(prop.getJigsaw(), prop.getPicClick());
            }
        }
        if (overrideType != null) {
            config.put(Const.CAPTCHA_TYPE, overrideType.getCodeValue());
        }
        if (captchaCacheServiceProvider != null) {
            captchaCacheServiceProvider.ifAvailable(service -> {
            });
        }
        return CaptchaServiceFactory.getInstance(config);
    }

    /**
     * @param prop 配置属性
     */
    Properties buildProperties(AjCaptchaProperties prop) {
        log.info("自定义配置项：{}", prop.toString());
        Properties config = new Properties();
        config.put("captcha.cacheType", prop.getCacheType().name());
        config.put("captcha.water.mark", prop.getWaterMark());
        config.put("captcha.font.type", prop.getFontType());
        config.put("captcha.type", prop.getType().getCodeValue());
        config.put("captcha.interference.options", prop.getInterferenceOptions());
        config.put("captcha.captchaOriginalPath.jigsaw", prop.getJigsaw());
        config.put("captcha.captchaOriginalPath.pic-click", prop.getPicClick());
        config.put("captcha.slip.offset", prop.getSlipOffset());
        config.put("captcha.aes.status", String.valueOf(prop.getAesStatus()));
        config.put("captcha.water.font", prop.getWaterFont());
        config.put("captcha.cache.number", prop.getCacheNumber());
        config.put("captcha.timing.clear", prop.getTimingClear());
        config.put("captcha.history.data.clear.enable", prop.isHistoryDataClearEnable() ? "1" : "0");
        config.put("captcha.req.frequency.limit.enable", prop.isReqFrequencyLimitEnable() ? "1" : "0");
        config.put("captcha.req.get.lock.limit", prop.getReqGetLockLimit() + "");
        config.put("captcha.req.get.lock.seconds", prop.getReqGetLockSeconds() + "");
        config.put("captcha.req.get.minute.limit", prop.getReqGetMinuteLimit() + "");
        config.put("captcha.req.check.minute.limit", prop.getReqCheckMinuteLimit() + "");
        config.put("captcha.req.verify.minute.limit", prop.getReqVerifyMinuteLimit() + "");
        return config;
    }

    /**
     * @param jigsaw 参数
     * @param picClick 参数
     */
    private static void initializeBaseMap(String jigsaw, String picClick) {
        ImageUtils.cacheBootImage(getResourcesImagesFile(jigsaw + "/original/*.png"),
                getResourcesImagesFile(jigsaw + "/slidingBlock/*.png"), getResourcesImagesFile(picClick + "/*.png"));
    }

    /**
     * @param path 参数
     */
    public static Map<String, String> getResourcesImagesFile(String path) {
        Map<String, String> imgMap = new HashMap<>();
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

        try {
            Resource[] resources = resolver.getResources(path);
            for (Resource resource : resources) {
                byte[] bytes = FileCopyUtils.copyToByteArray(resource.getInputStream());
                String base64 = Base64Utils.encodeToString(bytes);
                String filename = resource.getFilename();
                imgMap.put(filename, base64);
            }
        } catch (Exception e) {
            log.error("加载验证码图片资源失败, path={}", path, e);
        }

        return imgMap;
    }
}
