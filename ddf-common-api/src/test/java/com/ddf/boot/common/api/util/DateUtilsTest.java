package com.ddf.boot.common.api.util;

import com.ddf.boot.common.api.exception.BusinessException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.WeekFields;
import java.util.Date;
import java.util.TimeZone;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DateUtils 测试
 *
 * @author Codex
 * @since 2026/04/20
 */
class DateUtilsTest {

    @Test
    @DisplayName("应按月格式返回当月第一天秒级时间戳")
    void shouldResolveMonthFirstSecondsFromFormatterValue() {
        long expected = LocalDate.of(2024, 1, 1).atStartOfDay(ZoneOffset.ofHours(8)).toEpochSecond();

        assertEquals(expected, DateUtils.getMonthFirstSecondsByDayFormatter(202401));
    }

    @Test
    @DisplayName("应按天格式返回当天开始和结束秒级时间戳")
    void shouldResolveDayBoundarySeconds() {
        long expectedStart = LocalDate.of(2024, 1, 1).atStartOfDay(ZoneOffset.ofHours(8)).toEpochSecond();
        long expectedEnd = LocalDate.of(2024, 1, 1).atTime(23, 59, 59).atZone(ZoneOffset.ofHours(8)).toEpochSecond();

        assertEquals(expectedStart, DateUtils.getDayFirstSecondsByDayFormatter(20240101));
        assertEquals(expectedEnd, DateUtils.getDayLastSecondsByDayFormatter(20240101));
    }

    @Test
    @DisplayName("应按自然日返回开始和结束时间")
    void shouldBuildStartAndEndOfDay() {
        LocalDateTime time = DateUtils.date2LocalDateTime(Date.from(Instant.parse("2026-04-20T08:09:10Z")));

        assertEquals("2026-04-20 00:00:00", DateUtils.getStartOfDay(time).format(DateUtils.getStandardFormatter()));
        assertTrue(DateUtils.getEndOfDay(time).format(DateUtils.getStandardFormatter())
                .startsWith("2026-04-20 23:59:59"));
    }

    @Test
    @DisplayName("空生日应返回空星座和零年龄")
    void shouldHandleNullBirthdayGracefully() {
        assertNull(DateUtils.getZodiac(null));
        assertEquals(0, DateUtils.getAge(null));
    }

    @Test
    @DisplayName("应返回今天开始结束与剩余秒数的有效关系")
    void shouldKeepTodayBoundaryValuesConsistent() {
        long start = DateUtils.getTodayStartTimeSeconds();
        long end = DateUtils.getTodayEndTimeSeconds();
        long remain = DateUtils.getRemainingSecondsOfToday();
        long past = DateUtils.getPastSecondsOfStartToday();

        assertEquals(24 * 60 * 60 - 1, end - start);
        assertTrue(remain >= 0);
        assertTrue(past >= 0);
        assertTrue(remain + past <= 24 * 60 * 60);
    }

    @Test
    @DisplayName("应计算月首和月末日期")
    void shouldResolveMonthBoundaryDates() {
        LocalDate date = LocalDate.of(2024, 2, 18);

        assertEquals(LocalDate.of(2024, 2, 1), DateUtils.getMonthFirstDate(date));
        assertEquals(LocalDate.of(2024, 2, 29), DateUtils.getMonthLastDate(date));
    }

    @Test
    @DisplayName("calcPassedTodaySeconds 应返回当日已过去秒数")
    void shouldCalcPassedTodaySeconds() {
        long startSeconds = LocalDate.of(2024, 1, 1).atStartOfDay(ZoneOffset.ofHours(8)).toEpochSecond();
        assertEquals(0, DateUtils.calcPassedTodaySeconds(startSeconds));
        assertEquals(3600, DateUtils.calcPassedTodaySeconds(startSeconds + 3600));
        assertEquals(24 * 60 * 60 - 1, DateUtils.calcPassedTodaySeconds(startSeconds + 24 * 60 * 60 - 1));
    }

    @Test
    @DisplayName("isWeekend 应正确判断周末")
    void shouldJudgeWeekend() {
        assertTrue(DateUtils.isWeekend(20240106));
        assertTrue(DateUtils.isWeekend(20240107));
        assertFalse(DateUtils.isWeekend(20240108));
    }

    @Test
    @DisplayName("parseDay 与 toYmd 应互逆往返")
    void shouldRoundTripBetweenYmdAndLocalDate() {
        LocalDate date = LocalDate.of(2024, 2, 29);
        int ymd = DateUtils.toYmd(date);
        assertEquals(20240229, ymd);
        assertEquals(date, DateUtils.parseDay(ymd));
        assertNull(DateUtils.parseDay(null));
    }

    @Test
    @DisplayName("严格日格式不应把不存在的日历日纠正为月末")
    void shouldRejectInvalidCalendarDayInsteadOfCorrectingSilently() {
        // SMART 模式会把 20240231 纠正为 2024-02-29，把 20230229 纠正为 2023-02-28
        assertNull(DateUtils.parseDay(20240231));
        assertNull(DateUtils.parseDay(20230229));
        assertNull(DateUtils.parseDay(20241301));
        assertFalse(DateUtils.isWeekend(20240231));

        assertThrows(BusinessException.class, () -> DateUtils.getDayFirstSecondsByDayFormatter(20240231));
        assertThrows(BusinessException.class, () -> DateUtils.getDayLastSecondsByDayFormatter(20240231));
        assertThrows(BusinessException.class, () -> DateUtils.getMonthFirstSecondsByDayFormatter(202413));
    }

    @Test
    @DisplayName("合法日格式仍应解析为对应自然日边界")
    void shouldResolveValidDayFormatToNaturalDayBoundary() {
        LocalDate day = LocalDate.of(2024, 2, 29);

        assertEquals(day.atStartOfDay(ZoneId.of("Asia/Shanghai")).toEpochSecond(),
                DateUtils.getDayFirstSecondsByDayFormatter(20240229));
        assertEquals(day.atTime(LocalTime.MAX).atZone(ZoneId.of("Asia/Shanghai")).toEpochSecond(),
                DateUtils.getDayLastSecondsByDayFormatter(20240229));
        assertEquals(LocalDate.of(2024, 2, 1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toEpochSecond(),
                DateUtils.getMonthFirstSecondsByDayFormatter(202402));
    }

    @Test
    @DisplayName("周月边界应基于全局时区而非 JVM 默认时区")
    void shouldResolveBoundariesInGlobalZoneRatherThanJvmDefaultZone() {
        TimeZone defaultZone = TimeZone.getDefault();
        try {
            // 让 JVM 默认时区与全局时区错开，暴露依赖默认时区的实现
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            // 上海时区的周一零点，落到 UTC 时还是上周日
            long seconds = LocalDate.of(2026, 12, 14).atStartOfDay(ZoneId.of("Asia/Shanghai")).toEpochSecond();
            LocalDateTime time = DateUtils.date2LocalDateTime(new Date(seconds * 1000));

            assertEquals(LocalDate.of(2026, 12, 20), DateUtils.getWeekEnd(seconds));
            assertEquals(LocalDate.of(2026, 12, 31), DateUtils.getMonthEnd(seconds));
            assertEquals("20261214", DateUtils.formatYmdBySeconds(seconds));
            assertEquals("2026-12-14 00:00:00",
                    DateUtils.getStartOfDay(time).format(DateUtils.getStandardFormatter()));
            assertEquals(LocalDate.of(2026, 12, 1), DateUtils.getMonthFirstDate(time.toLocalDate()));
            assertEquals(LocalDate.of(2026, 12, 31), DateUtils.getMonthLastDate(time.toLocalDate()));
            assertEquals(20261231, DateUtils.getMonthEndFormatYmd(seconds));
            assertEquals(20261220, DateUtils.getWeekEndFormatYmd(seconds));
        } finally {
            TimeZone.setDefault(defaultZone);
        }
    }

    @Test
    @DisplayName("星座应按生日所在自然月日计算")
    void shouldResolveZodiacByBirthdayMonthAndDay() {
        assertEquals("水瓶座", DateUtils.getZodiac(LocalDate.of(2024, 1, 20)));
        assertEquals("摩羯座", DateUtils.getZodiac(LocalDate.of(2024, 1, 1)));
        assertEquals("巨蟹座", DateUtils.getZodiac(LocalDate.of(2024, 7, 15)));
        assertEquals("摩羯座", DateUtils.getZodiac(LocalDate.of(2024, 12, 25)));
    }

    @Test
    @DisplayName("年龄应按完整周岁计算")
    void shouldResolveAgeByCompletedYears() {
        LocalDate birthDay = LocalDate.of(1990, 6, 15);
        int expected = (int) ChronoUnit.YEARS.between(birthDay, LocalDate.now(DateUtils.CLOCK));

        assertEquals(expected, DateUtils.getAge(birthDay));
    }

    @Test
    @DisplayName("时分毫秒值应只取时刻部分")
    void shouldResolveHourMinuteMillisFromMoment() {
        LocalDateTime time = LocalDate.of(2024, 2, 18).atTime(8, 30, 15);

        assertEquals(8 * 60 * 60 * 1000L + 30 * 60 * 1000L, DateUtils.getMillionsOfHourMinute(time));
        assertEquals(DateUtils.getMillionsOfHourMinuteStr("08:30"), DateUtils.getMillionsOfHourMinute(time));
    }

    @Test
    @DisplayName("当前时间与当前日期应统一取自全局时钟")
    void shouldReadCurrentTimeFromGlobalClock() {
        String ymd = DateUtils.formatYmd();
        LocalDate expected = LocalDate.of(Integer.parseInt(ymd.substring(0, 4)),
                Integer.parseInt(ymd.substring(4, 6)), Integer.parseInt(ymd.substring(6, 8)));

        assertEquals(expected, LocalDate.now(DateUtils.CLOCK));
        assertEquals(LocalDate.now(DateUtils.CLOCK).get(WeekFields.ISO.weekOfWeekBasedYear()),
                DateUtils.currentYearWeek(0));
        assertTrue(Math.abs(DateUtils.currentTimeSeconds() - DateUtils.CLOCK.instant().getEpochSecond()) <= 1);
    }

    @Test
    @DisplayName("全局时区解析应支持启动参数覆盖、默认回退及非法值快速失败")
    void shouldResolveGlobalZoneIdFromStartupProperty() {
        assertEquals("customizer.infra.date.zone-id", DateUtils.GLOBAL_ZONE_ID_PROPERTY);
        assertEquals(ZoneId.of("Asia/Shanghai"), DateUtils.resolveGlobalZoneId(null));
        assertEquals(ZoneId.of("Asia/Shanghai"), DateUtils.resolveGlobalZoneId("   "));
        assertEquals(ZoneId.of("UTC"), DateUtils.resolveGlobalZoneId("UTC"));
        assertEquals(ZoneId.of("America/New_York"), DateUtils.resolveGlobalZoneId("  America/New_York  "));
        assertThrows(DateTimeException.class, () -> DateUtils.resolveGlobalZoneId("Invalid/Zone"));
    }
}
