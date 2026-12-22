package com.ddf.boot.common.alarm.channel;

import com.ddf.boot.common.alarm.enums.AlarmRedisKeyEnum;
import java.time.Duration;
import java.util.Objects;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 基于 Redis {@code SET NX EX} 的默认告警静默窗口实现；配置应用名时自动添加 {@code {applicationName}:} 命名空间前缀，
 * 确保业务自定义 {@code dedupKey} 在多应用共享 Redis 时互相隔离。
 *
 * @author snowball
 * @version 1.0
 */
public class RedisAlarmFrequencyControl implements AlarmFrequencyControl {

    private final StringRedisTemplate stringRedisTemplate;
    private final String applicationName;

    public RedisAlarmFrequencyControl(StringRedisTemplate stringRedisTemplate) {
        this(stringRedisTemplate, null);
    }

    public RedisAlarmFrequencyControl(StringRedisTemplate stringRedisTemplate, String applicationName) {
        this.stringRedisTemplate = Objects.requireNonNull(stringRedisTemplate, "stringRedisTemplate");
        this.applicationName = StringUtils.trimToNull(applicationName);
    }

    @Override
    public boolean tryAcquire(String alarmKey, Duration silenceWindow) {
        if (silenceWindow == null || silenceWindow.isZero() || silenceWindow.isNegative()) {
            return true;
        }
        String baseKey = AlarmRedisKeyEnum.ALARM_SILENCE_WINDOW.getKey(alarmKey);
        String key = applicationName != null ? applicationName + ":" + baseKey : baseKey;
        Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", silenceWindow);
        return Boolean.TRUE.equals(ok);
    }
}
