package com.ddf.boot.common.websocket.listeners;

import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.websocket.helper.WsNodeAddressHelper;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.env.Environment;

/**
 * 强制删除无效下线key
 *
 * @author dongfang.ding
 * @since 2020/9/17 0017 23:33
 */
public class RemoveOfflineKeyListener implements ApplicationListener<ContextRefreshedEvent>, ApplicationContextAware {

    private final WsSessionRegistry sessionRegistry;
    private final Environment environment;
    private final long startupMillis;
    private final AtomicBoolean startupCleaned = new AtomicBoolean(false);
    private volatile ApplicationContext applicationContext;

    public RemoveOfflineKeyListener(WsSessionRegistry sessionRegistry, Environment environment) {
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry must not be null");
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
        this.startupMillis = DateUtils.CLOCK.millis();
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        if (event == null || event.getApplicationContext() != this.applicationContext) {
            return;
        }
        if (startupCleaned.compareAndSet(false, true)) {
            clearOnline(startupMillis);
        }
    }

    /**
     * 清空当前服务的在线设备
     */
    public void clearOnline() {
        clearOnline(DateUtils.CLOCK.millis());
    }

    /**
     * 清空当前服务不晚于指定时间戳的历史在线设备
     */
    public void clearOnline(long maxStatusChangeTime) {
        String host = NetUtils.getLocalHostAddress();
        String port = String.valueOf(WsNodeAddressHelper.resolvePort(environment));
        sessionRegistry.clearNodeSessions(host, port, maxStatusChangeTime);
    }

    long getStartupMillis() {
        return startupMillis;
    }
}
