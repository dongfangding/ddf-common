package com.ddf.boot.common.redis.constant;

import com.ddf.boot.common.core.helper.SpringContextHolder;
import com.google.common.base.Joiner;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;
import reactor.util.annotation.NonNull;

/**
 * 以应用名作为命名空间前缀的 Redis Key 拼接器：{@code applicationName:key1:key2...}。
 * <p>
 * 按需动态读取 {@code spring.application.name}（不再在类加载期静态冻结），
 * 并提供 {@link #genKeyWithApp(String, String...)} 供构造注入应用名的模块显式调用。
 * </p>
 *
 * @author ropbot
 */
public class ApplicationNamedKeyGenerator {

    private static final String KEY_SPLIT = ":";
    private static final Joiner JOINER = Joiner.on(KEY_SPLIT);
    private static final String GLOBAL_NAME = "global";
    private static final String UNKNOWN_APP = "unknown";

    private static String resolveApplicationName() {
        return Optional.ofNullable(SpringContextHolder.getApplicationContext())
                .map(ctx -> ctx.getEnvironment().getProperty("spring.application.name"))
                .filter(StringUtils::isNotBlank)
                .orElse(UNKNOWN_APP);
    }

    /**
     * 使用当前容器动态读取的 {@code spring.application.name} 拼凑 key。
     */
    public static String genKey(@NonNull String... keys) {
        return genKey(false, keys);
    }

    /**
     * 拼凑 key；当 {@code ignoreApplicationName=true} 时使用 {@code global} 前缀。
     */
    public static String genKey(boolean ignoreApplicationName, @NonNull String... keys) {
        String prefix = ignoreApplicationName ? GLOBAL_NAME : resolveApplicationName();
        return genKeyWithApp(prefix, keys);
    }

    /**
     * 使用显式传入的应用名拼凑 key（零 Spring 容器依赖，适合注入式模块与单元测试）。
     */
    public static String genKeyWithApp(String applicationName, @NonNull String... keys) {
        String prefix = StringUtils.isNotBlank(applicationName) ? applicationName : UNKNOWN_APP;
        String[] params = new String[keys.length + 1];
        params[0] = prefix;
        System.arraycopy(keys, 0, params, 1, keys.length);
        return JOINER.join(params);
    }

    /**
     * 无前缀直接拼接 key。
     */
    public static String genNormalKey(@NonNull String... keys) {
        return JOINER.join(keys);
    }
}
