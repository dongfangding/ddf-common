package com.ddf.boot.common.websocket.interceptor;

import cn.hutool.core.collection.CollUtil;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.helper.WsSessionRegistry;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.HandshakeParam;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * 握手前的拦截器，认证客户端是否允许握手
 *
 * @author dongfang.ding
 * @since 2019/8/20 11:46
 */
@Slf4j
public class DefaultHandshakeInterceptor implements HandshakeInterceptor {

    private static final String REAL_IP_HEADER = "X-Real-IP";

    private final WebSocketProperties webSocketProperties;
    private final List<HandshakeAuth> handshakeAuthList;
    private final WsSessionRegistry sessionRegistry;
    private final Clock clock;

    public DefaultHandshakeInterceptor(WebSocketProperties webSocketProperties, List<HandshakeAuth> handshakeAuthList,
            WsSessionRegistry sessionRegistry, Clock clock) {
        this.webSocketProperties = Objects.requireNonNull(webSocketProperties, "webSocketProperties must not be null");
        this.handshakeAuthList = handshakeAuthList;
        this.sessionRegistry = Objects.requireNonNull(sessionRegistry, "sessionRegistry must not be null");
        this.clock = clock == null ? DateUtils.CLOCK : clock;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
            Map<String, Object> attributes) throws Exception {
        ServletServerHttpRequest req = (ServletServerHttpRequest) request;
        HttpServletRequest servletRequest = req.getServletRequest();

        if (CollUtil.isEmpty(handshakeAuthList)) {
            response.getBody().write("没有实现的握手处理器".getBytes(StandardCharsets.UTF_8));
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            response.flush();
            return false;
        }

        AuthPrincipal authPrincipal = null;
        HandshakeParam handshakeParam = null;
        try {
            String tokenParam = servletRequest.getParameter(WebsocketConst.TOKEN_PARAMETER);
            String token = StringUtils.isBlank(tokenParam) ? null : URLDecoder.decode(tokenParam,
                    StandardCharsets.UTF_8);
            if (StringUtils.isNotBlank(token)) {
                if (webSocketProperties.isHandshakeTokenSecret()) {
                    EncryptProcessor encryptProcessor = sessionRegistry.resolveEncryptProcessor();
                    token = encryptProcessor.decryptHandshakeToken(token);
                }
                handshakeParam = JsonUtil.toBean(token, HandshakeParam.class);
                if (!validArgument(handshakeParam, response)) {
                    return false;
                }
            }
        } catch (Exception e) {
            log.warn("认证参数反序列化失败，type={}", e.getClass().getName());
            response.getBody().write("认证参数反序列化失败".getBytes(StandardCharsets.UTF_8));
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        for (HandshakeAuth handshakeAuth : handshakeAuthList) {
            authPrincipal = handshakeAuth.validPrincipal(request, response, wsHandler, attributes, handshakeParam);
            if (authPrincipal != null) {
                break;
            }
        }

        if (authPrincipal == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            response.getBody().write("所有认证器都无法验证参数身份".getBytes(StandardCharsets.UTF_8));
            return false;
        }

        if (StringUtils.isNotBlank(request.getHeaders().getFirst(REAL_IP_HEADER))) {
            attributes.put(WebsocketConst.CLIENT_REAL_IP, request.getHeaders().getFirst(REAL_IP_HEADER));
        } else {
            attributes.put(WebsocketConst.CLIENT_REAL_IP, req.getRemoteAddress().getAddress().getHostAddress());
        }
        attributes.put(WebsocketConst.SERVER_IP, NetUtils.getLocalHostAddress());
        attributes.put(WebsocketConst.PRINCIPAL_KEY, authPrincipal);

        WebSocketSessionWrapper oldSession = sessionRegistry.get(authPrincipal);
        if (oldSession != null && WebSocketSessionWrapper.STATUS_ON_LINE.equals(oldSession.getStatus())) {
            try {
                if (authPrincipal.getTimeStamp() != null && oldSession.getAuthPrincipal() != null && Objects.equals(
                        authPrincipal.getTimeStamp(), oldSession.getAuthPrincipal().getTimeStamp())) {
                    log.error("同一设备登录时间戳不允许多次使用！");
                    return false;
                }
                String newClientAddress = req.getRemoteAddress().getAddress().getHostAddress();
                oldSession.getWebSocketSession().sendMessage(
                        new TextMessage("账号在别处[" + newClientAddress + "]登陆，即将断开连接。。。"));
                oldSession.getWebSocketSession().close();
            } catch (Exception exception) {
                log.error("关闭旧会话失败，type={}", exception.getClass().getName());
            }
        }
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
            Exception exception) {

    }

    private boolean validArgument(HandshakeParam handshakeParam, ServerHttpResponse response) throws IOException {
        if (StringUtils.isAnyBlank(handshakeParam.getAccessKeyId(), handshakeParam.getAuthCode())) {
            log.warn("关键字信息和授权码都不能为空");
            response.getBody().write("关键字信息和授权码都不能为空".getBytes(StandardCharsets.UTF_8));
            return false;
        }

        if (handshakeParam.getLoginType() == null) {
            log.error("登录类型不能为空！");
            response.getBody().write("登录类型不能为空".getBytes(StandardCharsets.UTF_8));
            return false;
        }

        if (!webSocketProperties.isIgnoreAuthTimestamp()) {
            long now = clock.millis();
            if (Math.abs(now - handshakeParam.getCurrentTimeStamp()) > webSocketProperties.getValidAuthTimeStamp()) {
                log.error("认证参数已过期{}==>{}", now, handshakeParam.getCurrentTimeStamp());
                response.getBody().write("认证参数已过期%s==>%s".formatted(now, handshakeParam.getCurrentTimeStamp())
                        .getBytes(StandardCharsets.UTF_8));
                return false;
            }
        }
        return true;
    }
}
