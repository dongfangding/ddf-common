package com.ddf.boot.common.api.util;

import cn.hutool.core.net.NetUtil;
import java.net.InetAddress;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

/**
 * 网络相关工具类，缓存本机 IP 地址避免高频路径或日志线程重复执行 DNS / 网卡解析。
 * <p>
 * 仅在成功解析出有效地址（非空且非 {@link #UNKNOWN_HOST}）时固化缓存；
 * 解析失败时临时返回 {@link #UNKNOWN_HOST} 并在短暂冷却窗口后允许重试自愈，避免故障期热路径重试与日志风暴。
 * </p>
 *
 * @author snowball
 * @since 2026/12/16
 */
@Slf4j
public final class NetUtils {

    /**
     * 本机地址解析失败时的占位主机标识
     */
    public static final String UNKNOWN_HOST = "unknown";

    private static final long DEFAULT_FAILURE_RETRY_COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(30);

    private static final Supplier<String> DEFAULT_RESOLVER = NetUtils::resolveLocalHostAddress;

    private static final Object RESOLVE_LOCK = new Object();

    private static volatile Supplier<String> hostResolver = DEFAULT_RESOLVER;

    private static volatile long failureRetryCooldownNanos = DEFAULT_FAILURE_RETRY_COOLDOWN_NANOS;

    private static volatile String cachedHost;

    private static volatile long lastFailureNanos;

    private NetUtils() {
    }

    /**
     * 获取缓存的本机 IPv4 地址；解析失败时临时返回 {@link #UNKNOWN_HOST} 并在冷却窗口后允许单飞重试自愈。
     */
    public static String getLocalHostAddress() {
        String cached = cachedHost;
        if (isValidHost(cached)) {
            return cached;
        }
        long lastFail = lastFailureNanos;
        long cooldown = failureRetryCooldownNanos;
        if (lastFail != 0L && cooldown > 0L && (System.nanoTime() - lastFail) < cooldown) {
            return UNKNOWN_HOST;
        }
        synchronized (RESOLVE_LOCK) {
            cached = cachedHost;
            if (isValidHost(cached)) {
                return cached;
            }
            lastFail = lastFailureNanos;
            cooldown = failureRetryCooldownNanos;
            if (lastFail != 0L && cooldown > 0L && (System.nanoTime() - lastFail) < cooldown) {
                return UNKNOWN_HOST;
            }
            String resolved = hostResolver.get();
            if (isValidHost(resolved)) {
                cachedHost = resolved;
                lastFailureNanos = 0L;
                return resolved;
            }
            lastFailureNanos = System.nanoTime();
            return UNKNOWN_HOST;
        }
    }

    /**
     * 获取缓存的本机 IPv4 地址；解析失败时返回指定默认值。
     *
     * @param fallback 解析失败时的兜底值
     */
    public static String getLocalHostAddress(String fallback) {
        String address = getLocalHostAddress();
        if (!isValidHost(address)) {
            return fallback;
        }
        return address;
    }

    /**
     * 获取缓存的本机 {@code host:port} 地址字符串。
     *
     * @param port 监听端口
     */
    public static String getLocalAddress(int port) {
        return getLocalHostAddress() + ":" + port;
    }

    static void setHostResolverForTest(Supplier<String> resolver) {
        hostResolver = resolver != null ? resolver : DEFAULT_RESOLVER;
        cachedHost = null;
        lastFailureNanos = 0L;
    }

    static void setFailureCooldownNanosForTest(long cooldownNanos) {
        failureRetryCooldownNanos = Math.max(0L, cooldownNanos);
    }

    static void resetForTest() {
        hostResolver = DEFAULT_RESOLVER;
        failureRetryCooldownNanos = DEFAULT_FAILURE_RETRY_COOLDOWN_NANOS;
        cachedHost = null;
        lastFailureNanos = 0L;
    }

    private static boolean isValidHost(String host) {
        return StringUtils.isNotBlank(host) && !UNKNOWN_HOST.equals(host);
    }

    private static String resolveLocalHostAddress() {
        try {
            String host = NetUtil.getLocalhostStr();
            if (isValidHost(host)) {
                return host;
            }
        } catch (Exception e) {
            log.warn("通过 Hutool NetUtil 解析本机地址失败，将回退到 InetAddress", e);
        }
        try {
            String host = InetAddress.getLocalHost().getHostAddress();
            if (isValidHost(host)) {
                return host;
            }
        } catch (Exception e) {
            log.warn("通过 InetAddress 解析本机地址失败，将临时返回 {}", UNKNOWN_HOST, e);
        }
        return UNKNOWN_HOST;
    }
}
