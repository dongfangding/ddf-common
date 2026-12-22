package com.ddf.boot.common.websocket.helper;

import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.core.helper.EnvironmentHelper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.env.Environment;
import org.springframework.lang.Nullable;

/**
 * WebSocket 节点本机端口与地址统一解析工具
 * <p>
 * 统一解析顺序：优先 {@code local.server.port}（适配随机端口等场景），其次 {@code server.port}，
 * 均缺失或非法时回退默认端口 {@value #DEFAULT_PORT}，避免多处分别读取导致端口不一致、NPE 或静默跳过清理。
 *
 * @author dongfang.ding
 */
@Slf4j
public final class WsNodeAddressHelper {

    /**
     * 未配置端口或端口非法时回退的默认 Web 监听端口
     */
    public static final int DEFAULT_PORT = 8080;
    private static final String LOCAL_SERVER_PORT_KEY = "local.server.port";
    private static final String SERVER_PORT_KEY = "server.port";
    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65535;

    private WsNodeAddressHelper() {
    }

    /**
     * 从 Spring {@link Environment} 统一解析本机监听端口。
     */
    public static int resolvePort(@Nullable Environment environment) {
        if (environment == null) {
            return DEFAULT_PORT;
        }
        Integer localPort = parsePort(environment.getProperty(LOCAL_SERVER_PORT_KEY), LOCAL_SERVER_PORT_KEY);
        if (localPort != null) {
            return localPort;
        }
        Integer serverPort = parsePort(environment.getProperty(SERVER_PORT_KEY), SERVER_PORT_KEY);
        if (serverPort != null) {
            return serverPort;
        }
        return DEFAULT_PORT;
    }

    /**
     * 从 {@link EnvironmentHelper} 统一解析本机监听端口（不依赖私有字段反射，非法值或异常时回退默认端口）。
     */
    public static int resolvePort(@Nullable EnvironmentHelper environmentHelper) {
        if (environmentHelper == null) {
            return DEFAULT_PORT;
        }
        try {
            int port = environmentHelper.getPort();
            if (isValidPort(port)) {
                return port;
            }
            log.warn("EnvironmentHelper 返回非法端口 [{}]，回退默认端口 {}", port, DEFAULT_PORT);
        } catch (RuntimeException e) {
            log.warn("通过 EnvironmentHelper 获取端口失败，回退默认端口 {}", DEFAULT_PORT, e);
        }
        return DEFAULT_PORT;
    }

    /**
     * 基于 Spring {@link Environment} 解析本机 {@code host:port} 节点地址。
     */
    public static String resolveLocalAddress(@Nullable Environment environment) {
        return NetUtils.getLocalAddress(resolvePort(environment));
    }

    /**
     * 基于 {@link EnvironmentHelper} 解析本机 {@code host:port} 节点地址。
     */
    public static String resolveLocalAddress(@Nullable EnvironmentHelper environmentHelper) {
        return NetUtils.getLocalAddress(resolvePort(environmentHelper));
    }

    @Nullable
    private static Integer parsePort(@Nullable String rawPort, String propertyKey) {
        if (StringUtils.isBlank(rawPort)) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(rawPort.trim());
            if (isValidPort(parsed)) {
                return parsed;
            }
            log.warn("配置项 {}={} 超出有效端口范围 [1, 65535]，忽略该值", propertyKey, rawPort);
        } catch (NumberFormatException e) {
            log.warn("配置项 {}={} 不是合法整数端口，忽略该值", propertyKey, rawPort);
        }
        return null;
    }

    private static boolean isValidPort(int port) {
        return port >= MIN_PORT && port <= MAX_PORT;
    }
}
