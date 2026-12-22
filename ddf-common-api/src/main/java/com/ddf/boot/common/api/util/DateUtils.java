package com.ddf.boot.common.api.util;

import cn.hutool.core.date.Zodiac;
import cn.hutool.core.util.NumberUtil;
import com.ddf.boot.common.api.exception.BaseErrorCallbackCode;
import com.ddf.boot.common.api.exception.BusinessException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.WeekFields;
import java.util.Date;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.lang.Nullable;

/**
 * <p>日期时间工具类，全局遵循以下约定：</p>
 * <ul>
 *     <li>当前时间统一取自 {@link #CLOCK}，不散落调用 {@code new Date()} 或 {@code LocalDateTime.now()}；</li>
 *     <li>时区统一使用 {@link #GLOBAL_ZONE_ID}，不依赖 JVM 默认时区；</li>
 *     <li>日粒度（yyyyMMdd）统一使用严格格式化器 {@link #DAY_FORMATTER}，避免非法日历日被静默纠正为月末；</li>
 *     <li>类型约定：自然日边界（某月第一天、某周最后一天等）返回 {@link LocalDate}，时刻返回 epoch 秒或
 *     {@link LocalDateTime}；{@link Date} 只保留在遗留互操作入口（{@link #formatDate(Date)}、
 *     {@link #date2LocalDateTime(Date)}、{@link #asDate(LocalDateTime)}）。</li>
 * </ul>
 */
@Slf4j
public class DateUtils {

    public static final String TIME_SPLIT = ":";

    public static final DateTimeFormatter STANDARD_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static final DateTimeFormatter STANDARD_NUMBER_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    public static final DateTimeFormatter DAY_INTEGER_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    /**
     * yyyyMMdd 严格格式化器（BASIC_ISO_DATE 为 STRICT 模式，
     * 不会把 20240231 这类不存在的日历日悄悄纠正为月末），日粒度统计统一使用该格式化器
     */
    public static final DateTimeFormatter DAY_FORMATTER = DateTimeFormatter.BASIC_ISO_DATE;

    public static final DateTimeFormatter HOUR_INTEGER_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHH");

    public static final DateTimeFormatter MONTH_INTEGER_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");

    /**
     * 全局时区 JVM 启动参数名（如 {@code -Dcustomizer.infra.date.zone-id=UTC}），仅在类加载时生效
     */
    public static final String GLOBAL_ZONE_ID_PROPERTY = "customizer.infra.date.zone-id";

    /**
     * 全局默认时区 ID
     */
    public static final String DEFAULT_ZONE_ID = "Asia/Shanghai";

    /**
     * 全局默认时区，类加载时优先读取 JVM 启动参数 {@value #GLOBAL_ZONE_ID_PROPERTY}，
     * 未配置时默认 {@value #DEFAULT_ZONE_ID}；所有无显式时区参数的方法统一使用此时区
     */
    public static final ZoneId GLOBAL_ZONE_ID = resolveGlobalZoneId(System.getProperty(GLOBAL_ZONE_ID_PROPERTY));

    /**
     * 全局默认时区时钟对象，所有"当前时间"统一以此为准
     */
    public static final Clock CLOCK = Clock.system(GLOBAL_ZONE_ID);

    /**
     * 解析全局时区配置，未配置或空白时回退到 {@value #DEFAULT_ZONE_ID}；非法时区直接抛异常快速失败
     *
     * @param configuredZoneId 启动参数配置的时区 ID
     */
    static ZoneId resolveGlobalZoneId(@Nullable String configuredZoneId) {
        if (StringUtils.isBlank(configuredZoneId)) {
            return ZoneId.of(DEFAULT_ZONE_ID);
        }
        return ZoneId.of(configuredZoneId.trim());
    }

    /**
     * 获取指定日期所在月的第一天
     *
     * @param date 日期
     */
    public static LocalDate getMonthFirstDate(LocalDate date) {
        return date.withDayOfMonth(1);
    }

    /**
     * 获取本月第一天秒时间戳
     *
     * @param timestampSeconds 秒时间戳
     */
    public static Long getMonthFirstSeconds(Long timestampSeconds) {
        return getMonthFirstDate(toLocalDate(timestampSeconds)).atStartOfDay(GLOBAL_ZONE_ID).toEpochSecond();
    }

    /**
     * 根据指定月份获取本月第一天秒时间戳
     *
     * @param month 月格式化形式，格式为yyyyMM
     */
    public static Long getMonthFirstSecondsByDayFormatter(Integer month) {
        return parseDayOrThrow(month + "01").atStartOfDay(GLOBAL_ZONE_ID).toEpochSecond();
    }

    /**
     * 根据指定天获取本天第一天秒时间戳
     *
     * @param monthDay 天格式化形式，格式为yyyyMMdd
     */
    public static Long getDayFirstSecondsByDayFormatter(Integer monthDay) {
        return parseDayOrThrow(String.valueOf(monthDay)).atStartOfDay(GLOBAL_ZONE_ID).toEpochSecond();
    }

    /**
     * 根据指定天获取本天最后一秒时间戳
     *
     * @param monthDay 天格式化形式，格式为yyyyMMdd
     */
    public static Long getDayLastSecondsByDayFormatter(Integer monthDay) {
        return parseDayOrThrow(String.valueOf(monthDay)).atTime(LocalTime.MAX).atZone(GLOBAL_ZONE_ID).toEpochSecond();
    }

    /**
     * 获取指定日期所在月的最后一天
     *
     * @param date 日期
     */
    public static LocalDate getMonthLastDate(LocalDate date) {
        return date.withDayOfMonth(date.lengthOfMonth());
    }

    /**
     * 今天的开始时间戳（秒）
     */
    public static Long getTodayStartTimeSeconds() {
        return LocalDate.now(CLOCK).atStartOfDay(GLOBAL_ZONE_ID).toEpochSecond();
    }

    /**
     * 今天的开始时间戳（毫秒）
     */
    public static Long getTodayStartTimeMillis() {
        return LocalDate.now(CLOCK).atStartOfDay(GLOBAL_ZONE_ID).toInstant().toEpochMilli();
    }

    /**
     * 今天的结束时间戳（秒）
     */
    public static Long getTodayEndTimeSeconds() {
        return LocalDate.now(CLOCK).atTime(LocalTime.MAX).atZone(GLOBAL_ZONE_ID).toEpochSecond();
    }

    /**
     * 获取今天还剩多少秒
     */
    public static Long getRemainingSecondsOfToday() {
        return getTodayEndTimeSeconds() - currentTimeSeconds();
    }

    /**
     * 获取当天时间在今天开始时间后已过去多少秒
     */
    public static Long getPastSecondsOfStartToday() {
        return currentTimeSeconds() - getTodayStartTimeSeconds();
    }

    /**
     * 基于生日，计算星座
     *
     * @param birthDay 生日
     */
    public static String getZodiac(@Nullable LocalDate birthDay) {
        if (Objects.isNull(birthDay)) {
            return null;
        }
        // hutool 的 Zodiac#getZodiac(int, int) 使用 0 起始的月份
        return Zodiac.getZodiac(birthDay.getMonthValue() - 1, birthDay.getDayOfMonth());
    }

    /**
     * 基于生日，计算当前年龄
     *
     * @param birthDay 生日
     */
    public static Integer getAge(@Nullable LocalDate birthDay) {
        if (Objects.isNull(birthDay)) {
            return 0;
        }
        return (int) ChronoUnit.YEARS.between(birthDay, LocalDate.now(CLOCK));
    }

    /**
     * 获取指定时刻对应时:分的毫秒值（日期部分不参与计算）
     *
     * @param date 时刻
     */
    public static long getMillionsOfHourMinute(LocalDateTime date) {
        return date.getHour() * 60 * 60 * 1000L + date.getMinute() * 60 * 1000L;
    }

    /**
     * 获取时分对应的毫秒值，字符格式固定为时:分
     *
     * @see DateUtils#TIME_SPLIT
     */
    public static long getMillionsOfHourMinuteStr(String hourMinuteStr) {
        final int[] hourMinute = checkHourMinute(hourMinuteStr);
        int hour = hourMinute[0];
        int minute = hourMinute[1];
        return (long) hour * 60 * 60 * 1000 + (long) minute * 60 * 1000;
    }

    /**
     * 校验时分格式
     *
     * @param hourMinuteStr 时分时间字符串
     * @return [0] 时 [1] 分
     */
    public static int[] checkHourMinute(String hourMinuteStr) {
        if (StringUtils.isBlank(hourMinuteStr) || !hourMinuteStr.contains(TIME_SPLIT)) {
            throw new IllegalArgumentException(String.format("[%s]格式有误，没有包含%s", hourMinuteStr, TIME_SPLIT));
        }
        final String[] split = hourMinuteStr.split(TIME_SPLIT);
        if (split.length != 2 || !NumberUtil.isNumber(split[0].trim()) || !NumberUtil.isNumber(split[1].trim())) {
            throw new IllegalArgumentException(hourMinuteStr);
        }
        final int hour = Integer.parseInt(split[0].trim());
        final int minute = Integer.parseInt(split[1].trim());
        if (hour < 0 || hour > 23) {
            throw new IllegalArgumentException(String.format("【%s】小时只能位于0到23之间", hour));
        }
        if (minute < 0 || minute > 59) {
            throw new IllegalArgumentException(String.format("【%s】分钟只能位于0到59之间", minute));
        }
        return new int[] {hour, minute};
    }

    /**
     * 使用全局默认时区 LocalDateTime 转 Instant
     */
    public static Instant toDefaultInstant(LocalDateTime localDateTime) {
        return Objects.isNull(localDateTime) ? null : localDateTime.atZone(GLOBAL_ZONE_ID).toInstant();
    }

    /**
     * 使用全局默认时区 LocalDateTime 转毫秒时间戳
     */
    public static Long toDefaultMills(LocalDateTime localDateTime) {
        final Instant instant = toDefaultInstant(localDateTime);
        return Objects.isNull(instant) ? null : instant.toEpochMilli();
    }

    /**
     * 使用全局默认时区 LocalDateTime 转秒时间戳
     */
    public static Long toDefaultSeconds(LocalDateTime localDateTime) {
        Instant instant = toDefaultInstant(localDateTime);
        return Objects.isNull(instant) ? null : instant.getEpochSecond();
    }

    /**
     * 根据秒时间戳转换为全局默认时区 LocalDateTime
     */
    public static LocalDateTime ofSeconds(long seconds) {
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), GLOBAL_ZONE_ID);
    }

    /**
     * 秒时间戳转全局默认时区 LocalDate
     */
    public static LocalDate toLocalDate(long seconds) {
        return Instant.ofEpochSecond(seconds).atZone(GLOBAL_ZONE_ID).toLocalDate();
    }

    /**
     * 根据毫秒时间戳转换为全局默认时区 LocalDateTime
     */
    public static LocalDateTime ofMillis(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), GLOBAL_ZONE_ID);
    }

    /**
     * 获取下个星期的第一天
     */
    public static LocalDate nextWeekFirstDay() {
        return LocalDate.now(CLOCK).plusWeeks(1).with(DayOfWeek.MONDAY);
    }

    /**
     * 获取下个星期的最后一天
     */
    public static LocalDate nextWeekEndDay() {
        return LocalDate.now(CLOCK).plusWeeks(1).with(DayOfWeek.SUNDAY);
    }

    /**
     * 获取下个月的第一天
     */
    public static LocalDate nextMonthFirstDay() {
        return LocalDate.now(CLOCK).plusMonths(1).withDayOfMonth(1);
    }

    /**
     * 获取下个月的最后一天
     */
    public static LocalDate nextMonthEndDay() {
        return getMonthLastDate(LocalDate.now(CLOCK).plusMonths(1));
    }

    /**
     * 获取下一年的第一天
     */
    public static LocalDate nextYearFirstDay() {
        return LocalDate.now(CLOCK).plusYears(1).withDayOfYear(1);
    }

    /**
     * 获取下一年的最后一天
     */
    public static LocalDate nextYearEndDay() {
        final LocalDate nextYear = LocalDate.now(CLOCK).plusYears(1);
        return nextYear.withDayOfYear(nextYear.lengthOfYear());
    }

    /**
     * 获取本周的最后一天
     */
    public static LocalDate getWeekEnd() {
        return weekEnd(LocalDate.now(CLOCK));
    }

    /**
     * 获取指定时间所在周的最后一天
     */
    public static LocalDate getWeekEnd(Long currentSeconds) {
        return weekEnd(toLocalDate(currentSeconds));
    }

    /**
     * 获取本周的最后一天，格式化为 yyyyMMdd
     */
    public static Integer getWeekEndFormatYmd() {
        return toYmd(getWeekEnd());
    }

    /**
     * 根据当前时间秒，获取所在周的最后一天，格式化为 yyyyMMdd
     */
    public static Integer getWeekEndFormatYmd(Long currentSeconds) {
        return toYmd(getWeekEnd(currentSeconds));
    }

    /**
     * 获取当前毫秒时间戳
     */
    public static Long currentTimeMills() {
        return CLOCK.instant().toEpochMilli();
    }

    /**
     * 获取当前秒时间戳
     */
    public static Long currentTimeSeconds() {
        return CLOCK.instant().getEpochSecond();
    }

    /**
     * 获取指定时间所在月的最后一天
     */
    public static LocalDate getMonthEnd(Long currentSeconds) {
        return getMonthLastDate(toLocalDate(currentSeconds));
    }

    /**
     * 获取本月的最后一天，格式化为 yyyyMMdd
     */
    public static Integer getMonthEndFormatYmd() {
        return toYmd(getMonthLastDate(LocalDate.now(CLOCK)));
    }

    /**
     * 根据当前时间秒，获取所在月的最后一天，格式化为 yyyyMMdd
     */
    public static Integer getMonthEndFormatYmd(Long currentSeconds) {
        return toYmd(getMonthEnd(currentSeconds));
    }

    /**
     * 当前年月日，格式 yyyyMMdd
     */
    public static Integer currentYearMonthDay() {
        return toYmd(LocalDate.now(CLOCK));
    }

    /**
     * 当前年月日（校准偏移）
     *
     * @param calibration 0 今天, -1 昨天, 1 明天
     */
    public static Integer currentYearMonthDay(int calibration) {
        return toYmd(LocalDate.now(CLOCK).plusDays(calibration));
    }

    /**
     * 当前年月日小时（校准偏移）
     *
     * @param calibration 0 当前小时, -1 前一小时, 1 后一小时
     */
    public static Integer currentYearMonthDayHour(int calibration) {
        return Integer.parseInt(
                HOUR_INTEGER_FORMATTER.format(LocalDateTime.now(CLOCK).plusHours(calibration)));
    }

    /**
     * 当前年份周（校准偏移），周一为一周开始，与类内其他周方法保持同一口径
     *
     * @param calibration 0 本周, -1 上周, 1 下周
     */
    public static Integer currentYearWeek(int calibration) {
        return LocalDate.now(CLOCK).plusWeeks(calibration).get(WeekFields.ISO.weekOfWeekBasedYear());
    }

    /**
     * 格式化 LocalDateTime 为 yyyyMMdd 整数
     */
    public static Integer formatYearMonthDay(LocalDateTime localDateTime) {
        return Integer.parseInt(DAY_INTEGER_FORMATTER.format(localDateTime));
    }

    /**
     * 当前年月日，格式 yyyyMMdd 字符串
     */
    public static String formatYmd() {
        return DAY_INTEGER_FORMATTER.format(LocalDate.now(CLOCK));
    }

    /**
     * 当前年月，格式 yyyyMM 字符串
     */
    public static String currentYm() {
        return MONTH_INTEGER_FORMATTER.format(LocalDate.now(CLOCK));
    }

    /**
     * 根据秒时间戳格式化为 yyyyMMdd 整数
     */
    public static Integer formatYearMonthDayBySeconds(Long seconds) {
        return Integer.parseInt(
                DAY_INTEGER_FORMATTER.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), GLOBAL_ZONE_ID)));
    }

    /**
     * 根据秒时间戳格式化为 yyyyMMdd 字符串
     */
    public static String formatYmdBySeconds(Long seconds) {
        return DAY_INTEGER_FORMATTER.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), GLOBAL_ZONE_ID));
    }

    /**
     * 根据毫秒时间戳格式化为 yyyyMMdd 整数
     */
    public static Integer formatYearMonthDayByMillis(Long milli) {
        return Integer.parseInt(
                DAY_INTEGER_FORMATTER.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(milli), GLOBAL_ZONE_ID)));
    }

    /**
     * 根据毫秒时间戳格式化为 yyyyMMdd 字符串
     */
    public static String formatYmdByMilli(Long milli) {
        return DAY_INTEGER_FORMATTER.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(milli), GLOBAL_ZONE_ID));
    }

    /**
     * 当前年月，格式 yyyyMM 整数
     */
    public static Integer currentYearMonth() {
        return Integer.parseInt(MONTH_INTEGER_FORMATTER.format(LocalDate.now(CLOCK)));
    }

    /**
     * 当前年月（校准偏移）
     *
     * @param calibration 0 当月, -1 上月, 1 下月
     */
    public static Integer currentYearMonth(int calibration) {
        return Integer.parseInt(
                MONTH_INTEGER_FORMATTER.format(LocalDate.now(CLOCK).plusMonths(calibration)));
    }

    /**
     * 根据秒时间戳格式化为 yyyyMM 整数
     */
    public static Integer formatYearMonthBySeconds(Long seconds) {
        return Integer.parseInt(MONTH_INTEGER_FORMATTER.format(
                LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), GLOBAL_ZONE_ID)));
    }

    /**
     * 格式化 LocalDateTime 为 yyyyMM 整数
     */
    public static Integer formatYearMonth(LocalDateTime localDateTime) {
        return Integer.parseInt(MONTH_INTEGER_FORMATTER.format(localDateTime));
    }

    /**
     * 返回标准日期时间格式化器
     */
    public static DateTimeFormatter getStandardFormatter() {
        return STANDARD_FORMATTER;
    }

    /**
     * 将秒时间戳标准格式化输出
     */
    public static String standardFormatSeconds(Long seconds) {
        return STANDARD_FORMATTER.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), GLOBAL_ZONE_ID));
    }

    /**
     * 将秒时间戳按指定格式输出
     */
    public static String standardFormatSeconds(Long seconds, DateTimeFormatter formatter) {
        return formatter.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), GLOBAL_ZONE_ID));
    }

    /**
     * 将毫秒时间戳标准格式化输出
     */
    public static String standardFormatMillis(Long millis) {
        return STANDARD_FORMATTER.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), GLOBAL_ZONE_ID));
    }

    /**
     * 将秒时间戳标准数字格式化输出
     */
    public static String standardNumberFormatSeconds(Long seconds) {
        return STANDARD_NUMBER_FORMATTER.format(
                LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), GLOBAL_ZONE_ID));
    }

    /**
     * 使用全局默认时区格式化 Date
     */
    public static String formatDate(Date date, String format) {
        return LocalDateTime.ofInstant(date.toInstant(), GLOBAL_ZONE_ID).format(DateTimeFormatter.ofPattern(format));
    }

    /**
     * 格式化 LocalDateTime
     */
    public static String formatDate(LocalDateTime time, DateTimeFormatter format) {
        return format.format(time);
    }

    /**
     * 使用全局默认时区标准格式化 Date
     */
    public static String formatDate(Date date) {
        return STANDARD_FORMATTER.format(LocalDateTime.ofInstant(date.toInstant(), GLOBAL_ZONE_ID));
    }

    /**
     * Date 转全局默认时区 LocalDateTime
     */
    public static LocalDateTime date2LocalDateTime(Date date) {
        return LocalDateTime.ofInstant(date.toInstant(), GLOBAL_ZONE_ID);
    }

    /**
     * 获取日期的起始时间 如某天 00:00:00
     */
    public static LocalDateTime getStartOfDay(LocalDateTime time) {
        return time.with(LocalTime.MIN);
    }

    /**
     * 获取日期的结束时间 如某天 23:59:59
     */
    public static LocalDateTime getEndOfDay(LocalDateTime time) {
        return time.with(LocalTime.MAX);
    }

    /**
     * 获取前后指定小时的秒时间戳
     */
    public static long assignDateSeconds(int day, int hour) {
        return LocalDateTime.of(LocalDate.now(CLOCK).plusDays(day), LocalTime.of(hour, 0)).atZone(
                GLOBAL_ZONE_ID).toEpochSecond();
    }

    /**
     * 今天日期往后推 N 天，按指定格式返回
     */
    public static String getDateFormatByPlus(int num, String pattern) {
        return LocalDateTime.now(CLOCK).plusDays(num).format(DateTimeFormatter.ofPattern(pattern));
    }

    /**
     * LocalDateTime 转 Date
     */
    public static Date asDate(LocalDateTime localDateTime) {
        return Date.from(localDateTime.atZone(GLOBAL_ZONE_ID).toInstant());
    }

    /**
     * 判断两个秒时间戳是否是同一天（全局默认时区）
     */
    public static boolean isSameDay(long startTimeSeconds, long endTimeSeconds) {
        LocalDate day1 = Instant.ofEpochSecond(startTimeSeconds).atZone(GLOBAL_ZONE_ID).toLocalDate();
        LocalDate day2 = Instant.ofEpochSecond(endTimeSeconds).atZone(GLOBAL_ZONE_ID).toLocalDate();
        return day1.equals(day2);
    }

    /**
     * 计算两个秒时间戳之间的自然日间隔（全局默认时区）
     */
    public static long betweenDays(Long startTimeSeconds, Long endTimeSeconds) {
        LocalDate date1 = Instant.ofEpochSecond(startTimeSeconds).atZone(GLOBAL_ZONE_ID).toLocalDate();
        LocalDate date2 = Instant.ofEpochSecond(endTimeSeconds).atZone(GLOBAL_ZONE_ID).toLocalDate();
        return ChronoUnit.DAYS.between(date1, date2);
    }

    /**
     * 工作日还是休息日
     *
     * @param i 1: 昨天, 0: 今天
     */
    public static String isDayWorkDay(Integer i) {
        LocalDate target = LocalDate.now(CLOCK).minusDays(i);
        DayOfWeek dayOfWeek = target.getDayOfWeek();
        // 1: 周末, 0: 工作日
        int seed = dayOfWeek.getValue() > 5 ? 1 : 0;
        return switch (seed) {
            case 0 -> "weekday";
            case 1 -> "weekend";
            default -> "";
        };
    }

    /**
     * 判定指定秒时间戳已过去今日多少秒（全局默认时区）
     *
     * @param timeSeconds 秒时间戳
     */
    public static long calcPassedTodaySeconds(long timeSeconds) {
        final LocalDateTime localDateTime = ofSeconds(timeSeconds);
        return timeSeconds - toDefaultSeconds(getStartOfDay(localDateTime));
    }

    /**
     * 判断 yyyyMMdd 日期是否是周末，非法日期（null、格式错误、不存在的日历日）返回 false
     *
     * @param date 日期，格式 yyyyMMdd
     */
    public static boolean isWeekend(Integer date) {
        LocalDate day = parseDay(date);
        return day != null && day.getDayOfWeek().getValue() >= DayOfWeek.SATURDAY.getValue();
    }

    /**
     * yyyyMMdd 转 LocalDate，解析失败返回 null。
     * 使用 BASIC_ISO_DATE 严格解析，SMART 模式会把 20240231 这类不存在的日历日悄悄纠正为月末
     *
     * @param ymd 日期，格式 yyyyMMdd
     */
    public static LocalDate parseDay(Integer ymd) {
        if (ymd == null) {
            return null;
        }
        try {
            return LocalDate.parse(String.valueOf(ymd), DAY_FORMATTER);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * LocalDate 转 yyyyMMdd
     *
     * @param day 日期
     */
    public static int toYmd(LocalDate day) {
        return Integer.parseInt(day.format(DAY_INTEGER_FORMATTER));
    }

    /**
     * 指定日期所在周的最后一天（周一为一周开始）
     *
     * @param date 日期
     */
    private static LocalDate weekEnd(LocalDate date) {
        return date.with(DayOfWeek.SUNDAY);
    }

    /**
     * 严格解析 yyyyMMdd，非法日历日直接抛业务异常，不做静默纠正
     *
     * @param ymd 日期，格式 yyyyMMdd
     */
    private static LocalDate parseDayOrThrow(String ymd) {
        try {
            return LocalDate.parse(ymd, DAY_FORMATTER);
        } catch (DateTimeParseException e) {
            throw new BusinessException(BaseErrorCallbackCode.PARAM_ERROR.getCode(),
                    String.format("日期格式不正确，应为 yyyyMMdd: %s", ymd));
        }
    }
}
