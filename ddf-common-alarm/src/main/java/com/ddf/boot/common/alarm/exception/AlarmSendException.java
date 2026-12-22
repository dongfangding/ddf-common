package com.ddf.boot.common.alarm.exception;

/**
 * 告警投递失败异常（含网络故障、平台返回非成功码、渠道配额耗尽等），由告警分发器统一捕获隔离。
 *
 * @author snowball
 * @version 1.0
 */
public class AlarmSendException extends RuntimeException {

    public AlarmSendException(String message) {
        super(message);
    }

    public AlarmSendException(String message, Throwable cause) {
        super(message, cause);
    }
}
