package com.ddf.boot.common.core.util;

import cn.hutool.core.util.URLUtil;
import cn.hutool.http.HttpGlobalConfig;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import java.net.URI;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

/**
 * <p>资源链接工具类</p >
 *
 * @author network
 * @version 1.0
 * @since 2020/10/24 12:08
 */
@Slf4j
public class ResourceUrlUtil {

    private static final String START_PREFIX = "http";

    /**
     * 包装成http开头的绝对路径
     *
     * @param prefix http前缀
     * @param url 资源链接
     */
    public static String wrapAbsolutePath(String prefix, String url) {
        if (StringUtils.isEmpty(url) || StringUtils.isEmpty(prefix)) {
            return null;
        }
        if (isHttpStart(url)) {
            return url;
        }
        return prefix + "/" + url;
    }

    /**
     * 截取url路径前缀，获取相对路径
     *
     * @param prefix 前缀参数
     * @param url URL 地址
     */
    public static String wrapRelativePath(String prefix, String url) {
        if (StringUtils.isEmpty(url) || StringUtils.isEmpty(prefix)) {
            return null;
        }
        if (!isHttpStart(url)) {
            return url;
        }
        return url.substring(prefix.length());
    }

    /**
     * 将链接内容转换成base64字符串
     *
     * @param url URL 地址
     */
    public static String base64(String url) {
        try {
            HttpResponse response = HttpRequest.get(url).timeout(HttpGlobalConfig.getTimeout()).execute();
            byte[] bytes = response.bodyBytes();
            // data:image/jpeg;base64
            return Base64.getEncoder().encodeToString(bytes);
        } catch (Exception e) {
            log.error("", e);
            return null;
        }
    }

    /**
     * 是否是http开头的绝对路径
     *
     * @param url URL 地址
     */
    private static boolean isHttpStart(String url) {
        if (StringUtils.isEmpty(url)) {
            return false;
        }
        return url.startsWith(START_PREFIX);
    }

    /**
     * 获取 http 协议，blank 或非法 URL 返回 null
     *
     * @param path URL 地址
     */
    public static String getScheme(String path) {
        final URI uri = parseQuietly(path);
        return null == uri ? null : uri.getScheme();
    }

    /**
     * 获取域名，blank 或非法 URL 返回 null
     *
     * @param path URL 地址
     */
    public static String getDomain(String path) {
        final URI uri = parseQuietly(path);
        return null == uri ? null : uri.getHost();
    }

    /**
     * 获取资源相对路径，blank 或非法 URL 返回 null
     *
     * @param path URL 地址
     */
    public static String getRelativePath(String path) {
        final URI uri = parseQuietly(path);
        return null == uri ? null : uri.getPath();
    }

    /**
     * 安静地解析 URL。
     * <p>
     * hutool 的 {@code URLUtil.toURI(String)} 对非空输入只会返回 URI 或抛出 {@code UtilException}，
     * 不会返回 null，因此这里统一捕获解析异常并返回 null，兑现"非法 URL 返回 null"的契约，
     * 避免调用方拿到未预期的 RuntimeException。
     *
     * @param path URL 地址
     * @return 解析结果，blank 或非法 URL 时为 null
     */
    private static URI parseQuietly(String path) {
        if (StringUtils.isBlank(path)) {
            return null;
        }
        try {
            return URLUtil.toURI(path);
        } catch (Exception e) {
            log.debug("解析 URL 失败，返回 null, path = {}", path, e);
            return null;
        }
    }

}
