package com.ddf.boot.common.core.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

/**
 * 日志 ERROR 级别拦截事件，由日志模块发布、告警等上层模块按需监听。
 *
 * @author snowball
 * @version 1.0
 */
@Getter
public class LogErrorEvent extends ApplicationEvent {

    private final LogErrorEventPayload payload;

    public LogErrorEvent(Object source, LogErrorEventPayload payload) {
        super(source);
        this.payload = payload;
    }
}
