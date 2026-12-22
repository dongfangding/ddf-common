package com.ddf.boot.common.websocket.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.io.Serializable;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/**
 * 包装WebsocketSession
 *
 * @author dongfang.ding
 * @since 2019/9/24
 */
@Data
@NoArgsConstructor
public class WebSocketSessionWrapper implements Serializable {

    /**
     * 连接状态离线
     */
    public static final Integer STATUS_OFF_LINE = 0;
    /**
     * 连接状态在线
     */
    public static final Integer STATUS_ON_LINE = 1;

    /**
     * 连接认证对象
     */
    private AuthPrincipal authPrincipal;

    /**
     * ws的底层不允许并发发送消息，所以要么发送消息的方法是同步的，要么使用这个类来保证只有一个线程在发送消息
     */
    @JsonIgnore
    private transient ConcurrentWebSocketSessionDecorator webSocketSession;

    /**
     * 连接状态 0 离线 1在线
     */
    private volatile Integer status;

    /**
     * 连接状态变化后需要与数据库做同步，加一个标识代表是否已同步过，如果已同步的话，则不会触发数据库更新
     */
    private volatile boolean sync;

    /**
     * 连接状态最后一次变化的时间，单位毫秒
     */
    private volatile long statusChangeTime;

    /**
     * 会话上线时间戳（仅本机使用，避免重复下线覆盖上线时间导致条件删 Redis 放宽时间窗口）
     */
    @JsonIgnore
    private transient volatile long onlineTime;

    /**
     * 连接到服务器的地址
     */
    private String serverAddress;

    /**
     * 客户端地址
     */
    private String clientAddress;

    public WebSocketSessionWrapper(AuthPrincipal authPrincipal, ConcurrentWebSocketSessionDecorator webSocketSession,
            Integer status, boolean sync, long statusChangeTime, String serverAddress, String clientAddress) {
        this.authPrincipal = authPrincipal;
        this.webSocketSession = webSocketSession;
        this.status = status;
        this.sync = sync;
        this.statusChangeTime = statusChangeTime;
        this.onlineTime = statusChangeTime;
        this.serverAddress = serverAddress;
        this.clientAddress = clientAddress;
    }

}
