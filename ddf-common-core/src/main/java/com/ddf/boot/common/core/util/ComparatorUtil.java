package com.ddf.boot.common.core.util;

import cn.hutool.core.util.URLUtil;
import com.ddf.boot.common.core.model.IndexComparatorElement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;

/**
 * <p>description</p >
 *
 * @author Snowball
 * @version 1.0
 * @since 2025/03/15 18:05
 */
public class ComparatorUtil {


    /**
     * 比较两个以逗号分隔的图片字符串，找出新增和删除项（默认不处理替换）
     */
    public static List<IndexComparatorElement> compareDifference(String oldArrStr, String newArrStr) {
        String[] oldArr = StringUtils.isBlank(oldArrStr) ? new String[0] : oldArrStr.split(",");
        String[] newArr = StringUtils.isBlank(newArrStr) ? new String[0] : newArrStr.split(",");

        Set<String> oldSet = new HashSet<>(Arrays.asList(oldArr));
        Set<String> newSet = new HashSet<>(Arrays.asList(newArr));

        List<IndexComparatorElement> result = new ArrayList<>();

        // 新增项
        for (int i = 0; i < newArr.length; i++) {
            String img = newArr[i];
            if (!oldSet.contains(img)) {
                result.add(IndexComparatorElement.of(i, img, 1, null));
            }
        }

        // 删除项
        for (int i = 0; i < oldArr.length; i++) {
            String img = oldArr[i];
            if (!newSet.contains(img)) {
                result.add(IndexComparatorElement.of(i, img, 3, null));
            }
        }

        return result;
    }

    /**
     * 比较两个以逗号分隔的图片字符串，找出新增和删除项（默认不处理替换）, 因为传过来的参数没有强制索引，所以并不严谨。如下
     * System.out.println(compareWithWeakReplaceLast("a,b,c,q,x,y,z", "d,b,e,f,z"));
     * 输出
     * [第0位: 'a' 被替换为 'd', 第2位: 'c' 被替换为 'e', 第3位: 'q' 被替换为 'f', 第4位: 'x' (删除), 第5位: 'y' (删除)]
     * 最终逻辑流程如下：
     * 先处理新增/删除：按内容差集来判断。
     * 最后尝试找出成对的一增一删且索引相近的 → 视为替换
     * 替换 = 删除 + 新增（成对）
     * 位置越近，替换可信度越高
     * 替换的那对从新增/删除列表中移除，统一归入“替换”结果
     *
     * @param oldArrStr 参数
     * @param newArrStr 参数
     */
    public static List<IndexComparatorElement> compareWithWeakReplaceLast(String oldArrStr, String newArrStr) {
        String[] oldArr = StringUtils.isBlank(oldArrStr) ? new String[0] : oldArrStr.split(",");
        String[] newArr = StringUtils.isBlank(newArrStr) ? new String[0] : newArrStr.split(",");

        List<IndexComparatorElement> result = new ArrayList<>();
        List<IndexComparatorElement> addList = new ArrayList<>();
        List<IndexComparatorElement> delList = new ArrayList<>();

        Set<String> oldSet = new HashSet<>(Arrays.asList(oldArr));
        Set<String> newSet = new HashSet<>(Arrays.asList(newArr));

        // 1. 内容差异：新增
        for (int i = 0; i < newArr.length; i++) {
            String val = newArr[i];
            if (!oldSet.contains(val)) {
                addList.add(IndexComparatorElement.of(i, val, 1, null));
            }
        }

        // 2. 内容差异：删除
        for (int i = 0; i < oldArr.length; i++) {
            String val = oldArr[i];
            if (!newSet.contains(val)) {
                delList.add(IndexComparatorElement.of(i, val, 3, null));
            }
        }

        // 3. 尝试识别为替换（成对的一删一增，位置接近）
        List<IndexComparatorElement> handledAdd = new ArrayList<>();
        List<IndexComparatorElement> handledDel = new ArrayList<>();

        for (IndexComparatorElement del : delList) {
            for (IndexComparatorElement add : addList) {
                if (!handledAdd.contains(add) && Math.abs(del.getIndex() - add.getIndex()) <= 1) {
                    // 位置接近，判断为替换
                    result.add(IndexComparatorElement.of(add.getIndex(), add.getValue(), 2, del.getValue()));
                    handledAdd.add(add);
                    handledDel.add(del);
                    break;
                }
            }
        }

        // 剩下的新增/删除
        for (IndexComparatorElement add : addList) {
            if (!handledAdd.contains(add)) {
                result.add(add);
            }
        }
        for (IndexComparatorElement del : delList) {
            if (!handledDel.contains(del)) {
                result.add(del);
            }
        }

        return result;
    }



    /**
     * 用逗号分隔的字符串
     * 当一个元素匹配分隔后的数组中的元素时，就替换。
     * 最后返回最新的替换后的字符串
     *
     * @param originStr originSTR参数
     * @param matchStr 匹配字符串
     * @param replaceStr replaceSTR参数
     */
    public static String replaceSplitValueIfMatch(String originStr, String matchStr, String replaceStr) {
        if (StringUtils.isBlank(originStr)) {
            return replaceStr;
        }
        final String[] originArr = originStr.split(",");
        String[] newArray = Arrays.copyOf(originArr, originArr.length);
        for (int i = 0; i < newArray.length; i++) {
            if (newArray[i].contains(matchStr)) {
                newArray[i] = replaceStr;
            }
        }
        return String.join(",", newArray);
    }


    /**
     * 用逗号分隔的字符串
     * 当一个元素匹配分隔后的数组中的元素时，删除元素。
     * 最后返回最新的替换后的字符串
     *
     * @param originStr originSTR参数
     * @param matchStr 匹配字符串
     */
    public static String removeSplitValueIfMatch(String originStr, String matchStr) {
        return removeSplitValueIfMatch(originStr, Set.of(matchStr));
    }


    /**
     * 批量删除匹配的字符串
     * <p>
     * 匹配前双方都会按 URL path 归一化（规则见 {@link #normalizeSplitValue}），因此 {@code a.png}、{@code /a.png}、
     * {@code https://cdn/a.png} 会被视为同一元素；协议、域名、查询参数一律忽略，
     * <b>不可</b>用于基于域名的白名单 / 黑名单校验。归一化后为空的删除项会被忽略，不会删除 originStr 中的空分段。
     *
     * @param originStr originSTR参数
     * @param toRemove TOremove参数
     */
    public static String removeSplitValueIfMatch(String originStr, Set<String> toRemove) {
        if (StringUtils.isBlank(originStr)) {
            return "";
        }
        Set<String> finalToRemove = toRemove.stream()
                .map(ComparatorUtil::normalizeSplitValue)
                .filter(StringUtils::isNotEmpty)
                .collect(Collectors.toSet());
        return Arrays.stream(originStr.split(","))
                .filter(s -> !finalToRemove.contains(normalizeSplitValue(s)))
                .collect(Collectors.joining(","));
    }

    /**
     * 判断逗号分隔字符串中是否存在精确匹配的元素，匹配前对双方做 URL path 归一化。
     * <p>
     * <b>注意</b>：归一化后只比较 URL path，协议、域名、查询参数一律忽略，
     * 因此 {@code https://good.com/pay} 与 {@code https://evil.com/pay} 会被判为相等。
     * 本方法<b>不可</b>用于基于域名的白名单 / 黑名单校验，仅适用于同一 CDN 域名下的资源路径比对。
     *
     * @param originStr 逗号分隔的原字符串
     * @param matchStr 待匹配的元素
     */
    public static boolean containsSplitValueExact(String originStr, String matchStr) {
        if (StringUtils.isBlank(originStr) || StringUtils.isBlank(matchStr)) {
            return false;
        }
        final String normalizedMatch = normalizeSplitValue(matchStr);
        return Arrays.stream(originStr.split(",")).map(ComparatorUtil::normalizeSplitValue).anyMatch(
                normalizedMatch::equals);
    }

    /**
     * 把逗号分隔的元素归一化为可比较的 URL path 形式。
     * <p>
     * 规则：
     * <ol>
     *     <li>无协议的相对路径直接按路径处理 —— hutool 的 {@code URLUtil.url(String)} 会把它当作相对
     *     <b>当前工作目录</b>的 file URL 解析，得到的 path 带工作目录前缀，既与绝对 URL 的 path 不可比，
     *     也让结果依赖进程启动目录；</li>
     *     <li>有协议的 URL 取其 path；</li>
     *     <li>统一去掉开头的 "/"，使 {@code a.png}、{@code /a.png}、{@code https://cdn/a.png} 归一为同一形式，
     *     同时让 {@code http://host} 与 {@code http://host/} 也归一为同一形式。</li>
     * </ol>
     *
     * @param value 原始元素
     * @return 归一化后的 path
     */
    private static String normalizeSplitValue(String value) {
        if (StringUtils.isBlank(value)) {
            return "";
        }
        final String trimmedValue = StringUtils.trim(value);
        if (!SCHEME_PATTERN.matcher(trimmedValue).find()) {
            return StringUtils.stripStart(trimmedValue, "/");
        }
        try {
            final String path = URLUtil.url(trimmedValue).getPath();
            return StringUtils.stripStart(path == null ? "" : path, "/");
        } catch (Exception e) {
            return StringUtils.stripStart(trimmedValue, "/");
        }
    }

    /**
     * 匹配 scheme:// 前缀，用于区分「绝对 URL」与「相对路径」。
     */
    private static final Pattern SCHEME_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.\\-]*://");
}
