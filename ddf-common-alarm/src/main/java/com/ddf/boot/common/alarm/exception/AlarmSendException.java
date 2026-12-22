package com.ddf.boot.common.alarm.exception;

/**
 * 告警投递失败异常（含网络故障、平台返回非成功码、渠道配额耗尽等），由告警分发器统一捕获隔离。
 *
 * @author snowball
 * @version 1.0
 */
public class AlarmSendException extends RuntimeException {

    /**
     * 使用错误描述构造告警投递异常。
     *
     * @param message 错误描述
     */
    public AlarmSendException(String message) {
        super(message);
    }

    /**
     * 使用错误描述与根因构造告警投递异常。
     *
     * @param message 错误描述
     * @param cause 底层异常根因
     */
    public AlarmSendException(String message, Throwable cause) {
        super(message, cause);
    }
}
