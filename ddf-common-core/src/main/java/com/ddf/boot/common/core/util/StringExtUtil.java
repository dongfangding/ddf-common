package com.ddf.boot.common.core.util;


import cn.hutool.core.exceptions.ExceptionUtil;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

/**
 * 聚合String功能
 *
 * @author dongfang.ding on 2018/12/31
 */
@Slf4j
public class StringExtUtil {

    private static final String UNION_PAY_LOGIN_PASSWORD_POOL = "abcdefghijklmnopqrstuvwxyz";
    private static final String UNION_PAY_LOGIN_PASSWORD_CHAR = "@#*";
    private static final String UNION_PAY_PASSWORD_NUMBER = "0123456789";
    private static final int MAX = 16;
    private static final int MIN = 6;

    private static final String DATE_FORMAT = "yyyy-MM-dd";
    private static final String timeFormat = "yyyy-MM-dd HH:mm:ss";



    /**
     * 判断是否是英文字母，不区分大小写
     */
    public static boolean isEn(String str) {
        String regex = "^[a-zA-Z]+$";
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(str);
        return matcher.matches();
    }

    /**
     * 随机生成登录密码
     *
     * @return 随机生成的登录密码
     * @since 2019/9/25 17:51
     */
    public static String randomLoginPassword() {
        return randomLoginPassword(MIN, MAX);
    }

    /**
     * 随机生成密码
     *
     * @param minLength 最小长度
     * @param maxLength 最大长度
     * @return 随机生成的密码
     * @since 2019/9/25 17:51
     */
    public static String randomLoginPassword(int minLength, int maxLength) {
        if (minLength < MIN) {
            minLength = MIN;
        }
        if (maxLength > MAX) {
            maxLength = MAX;
        }
        Random random = new Random();
        int length = random.nextInt(maxLength - minLength + 1) + minLength;
        StringBuilder sbl = new StringBuilder(length);
        char randomStr;
        String pool = UNION_PAY_LOGIN_PASSWORD_POOL + UNION_PAY_LOGIN_PASSWORD_CHAR + UNION_PAY_PASSWORD_NUMBER;
        for (int i = 0; i < length; i++) {
            randomStr = pool.charAt(random.nextInt(pool.length()));
            if (i == 0) {
                while (UNION_PAY_LOGIN_PASSWORD_CHAR.indexOf(randomStr) != -1) {
                    randomStr = pool.charAt(random.nextInt(pool.length()));
                }
                sbl.append(Character.toString(randomStr).toUpperCase());
            }
            sbl.append(randomStr);
        }
        return sbl.toString();
    }

    /**
     * 生成6位支付密码
     *
     * @return 6位随机数字密码
     * @since 2019/9/25 17:59
     */
    public static String randomPayPassword() {
        Random random = new Random();
        String pool = UNION_PAY_PASSWORD_NUMBER;
        int length = 6;
        StringBuilder sbl = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sbl.append(pool.charAt(random.nextInt(pool.length())));
        }
        return sbl.toString();
    }


    /**
     * 根据当前时间生成指定长度的随机数
     *
     * @param length 长度
     */
    public static String randomString(int length) {
        String timeMillis = System.currentTimeMillis() + "";
        if (length <= timeMillis.length()) {
            return timeMillis;
        }
        // UUID长度是32，如果长度过长，生成一次UUID长度是不够的
        int loop = length % 32 == 0 ? length / 32 : length / 32 + 1;
        StringBuilder sbl = new StringBuilder();
        if (loop > 1) {
            for (int i = 0; i < loop; i++) {
                sbl.append(UUID.randomUUID().toString().replaceAll("-", ""));
            }
        } else {
            sbl.append(UUID.randomUUID().toString().replaceAll("-", ""));
        }
        return timeMillis + sbl.toString().substring(0, (length - timeMillis.length()));
    }

    /**
     * 将异常栈输出为字符串
     *
     * @param e E参数
     */
    public static String exceptionToStringNoLimit(Throwable e) {
        return ExceptionUtil.stacktraceToString(e, -1);
    }


    /**
     * 以指定格式分隔后进行固定格式拼接
     *
     * @param str STR参数
     * @param separator 分隔符
     */
    public static String getShortNameBySplit(String str, String separator) {
        return getShortNameBySplit(str, separator, separator);
    }

    /**
     * 以指定格式分隔后进行固定格式拼接
     *
     * @param str STR参数
     * @param separator 分隔符
     * @param replaceSeparator 参数
     */
    public static String getShortNameBySplit(String str, String separator, String replaceSeparator) {
        final String[] charArray = str.split(separator);
        final int size = charArray.length;
        if (size == 1) {
            return str;
        }
        final StringBuilder result = new StringBuilder();
        result.append(charArray[0].charAt(0));
        for (int i = 1; i < size; i++) {
            result.append(replaceSeparator).append(charArray[i].charAt(0));
        }
        return result.toString();
    }

    /**
     * 获取首字符小写字符串
     * 如HelloService --> helloService
     *
     * @param name 名称
     */
    public static String getFirstLowerCaseName(String name) {
        return name.substring(0, 1).toLowerCase() + name.substring(1);
    }


    /**
     * 是否有效http协议
     *
     * @param url URL 地址
     */
    public static boolean isValidHttpScheme(String url) {
        return StringUtils.isNotBlank(url) && (url.startsWith("http://") || url.startsWith("https://"));
    }

    /**
     * 更符合语义的Boolean解析方法
     *
     * @param value 参数值
     */
    public static Boolean parseBoolean(String value) {
        return Objects.equals(value, "1") || "true".equalsIgnoreCase(value);
    }

    /**
     * 逗号分隔字符串随机取一个元素，null 或空白输入返回空串。
     * <p>
     * 每个分段都会去掉首尾空白并跳过空分段，避免从宽松格式的配置（如 {@code "a, b"}、{@code ",a"}）
     * 中取到带空格或空串的值。
     *
     * @param str 逗号分隔字符串
     */
    public static String randomSplitElement(String str) {
        if (StringUtils.isBlank(str)) {
            return "";
        }
        final List<String> candidates = Arrays.stream(str.split(","))
                .map(String::trim)
                .filter(StringUtils::isNotEmpty)
                .collect(Collectors.toList());
        if (candidates.isEmpty()) {
            return "";
        }
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        final int randomIndex = ThreadLocalRandom.current().nextInt(0, candidates.size());
        return candidates.get(randomIndex);
    }

    /**
     * Long 列表拼接为分隔符分隔的字符串，null 列表或空列表返回空串，null 元素按空串处理，
     * null 分隔符按空串处理（与本方法其余部分的 null 宽容策略一致）
     *
     * @param list 列表
     * @param separator 分隔符
     */
    public static String join(List<Long> list, String separator) {
        if (list == null || list.isEmpty()) {
            return "";
        }
        return list.stream().map(v -> v == null ? "" : String.valueOf(v))
                .collect(Collectors.joining(StringUtils.defaultString(separator)));
    }

    /**
     * Long 列表拼接为逗号分隔的字符串，null 列表或空列表返回空串，null 元素按空串处理
     *
     * @param list 列表
     */
    public static String join(List<Long> list) {
        return join(list, ",");
    }

    /**
     * 解析字符串为 long，null 或解析失败时返回 0
     *
     * @param s 字符串
     */
    public static long parseLongOrZero(String s) {
        if (s == null) {
            return 0L;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    /**
     * 解析字符串为 Long，null 或解析失败时返回 null
     *
     * @param s 字符串
     */
    public static Long parseLongOrNull(String s) {
        if (s == null) {
            return null;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
