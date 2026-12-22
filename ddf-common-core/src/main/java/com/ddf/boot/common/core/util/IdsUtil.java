package com.ddf.boot.common.core.util;

import com.ddf.boot.common.core.helper.SpringContextHolder;
import com.ddf.boot.common.core.id.LocalIdGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;

/**
 * 本地雪花 ID 静态便捷入口（适用于非 Spring 托管的 DTO 工厂等场景）。
 * <p>
 * Spring Bean 请优先直接构造注入 {@link LocalIdGenerator}；本类不再在类加载期冻结
 * {@code GlobalProperties}，而是按当前 {@link ApplicationContext} 引用缓存已解析的
 * {@link LocalIdGenerator}，上下文刷新或切换后自动重新解析，无容器时安全回退默认实例。
 * </p>
 *
 * @author dongfang.ding
 * @since 2019/12/9 0009 11:35
 */
@Slf4j
public final class IdsUtil {

    private static final LocalIdGenerator FALLBACK = LocalIdGenerator.defaultInstance();

    private static volatile CachedGenerator cached;

    private IdsUtil() {
    }

    /**
     * 获取 string 格式的雪花 ID。
     */
    public static String getNextStrId() {
        return currentGenerator().nextStrId();
    }

    /**
     * 获取 long 类型的雪花 ID。
     */
    public static long getNextLongId() {
        return currentGenerator().nextLongId();
    }

    /**
     * 在雪花 ID 基础上附加 32 位十六进制 UUID。
     */
    public static String getUniqueId() {
        return currentGenerator().nextUniqueId();
    }

    private static LocalIdGenerator currentGenerator() {
        ApplicationContext context = SpringContextHolder.getApplicationContext();
        if (context == null) {
            cached = null;
            return FALLBACK;
        }
        CachedGenerator current = cached;
        if (current != null && current.context() == context) {
            return current.generator();
        }
        try {
            LocalIdGenerator bean = context.getBean(LocalIdGenerator.class);
            if (bean != null) {
                cached = new CachedGenerator(context, bean);
                return bean;
            }
        } catch (Exception e) {
            log.warn("从 ApplicationContext 解析 LocalIdGenerator 失败，本次临时回退默认实例", e);
        }
        return FALLBACK;
    }

    private record CachedGenerator(ApplicationContext context, LocalIdGenerator generator) {
    }
}
