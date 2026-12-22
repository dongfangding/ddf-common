package com.ddf.boot.common.websocket.helper;

import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.lock.DistributedLock;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.enumu.CacheKeyEnum;
import com.ddf.boot.common.websocket.exception.SocketSendException;
import com.ddf.boot.common.websocket.interceptor.EncryptProcessor;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.io.IOException;
import java.text.MessageFormat;
import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.lang.Nullable;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/**
 * WebSocket 会话注册表
 * <p>
 * 统一封装本机会话存储、Redis 集群在线状态同步（按主体唯一定位）以及加密消息发送能力，
 * 取代原静态 {@code WebsocketSessionStorage} 的类初始化期容器拉取与分散的 Redis key 拼接。
 *
 * @author dongfang.ding
 */
@Slf4j
public class WsSessionRegistry {

    private static final String LOCK_PATH = "/online_status";
    private static final int LOCAL_LOCK_STRIPES = 64;
    private static final int NODE_SESSION_SCAN_COUNT = 200;
    private static final Pattern ZK_DISALLOWED_CHARS = Pattern.compile("[\\u0000-\\u001F\\u007F-\\u009F]");
    private static final DefaultRedisScript<Long> CONDITIONAL_ACTIVE_HSET_SCRIPT = new DefaultRedisScript<>(
            "local v = redis.call('HGET', KEYS[1], ARGV[1]); "
                    + "local newTime = tonumber(ARGV[3]); "
                    + "if newTime == nil then return 0 end; "
                    + "if not v then "
                    + "redis.call('HSET', KEYS[1], ARGV[1], ARGV[2]); return 1 "
                    + "end; "
                    + "local ok, obj = pcall(cjson.decode, v); "
                    + "if not ok or type(obj) ~= 'table' then "
                    + "redis.call('HSET', KEYS[1], ARGV[1], ARGV[2]); return 1 "
                    + "end; "
                    + "local oldTime = tonumber(obj['statusChangeTime']); "
                    + "if oldTime == nil or oldTime <= newTime then "
                    + "redis.call('HSET', KEYS[1], ARGV[1], ARGV[2]); return 1 "
                    + "end; "
                    + "return 0",
            Long.class);
    private static final DefaultRedisScript<Long> CONDITIONAL_HDEL_SCRIPT = new DefaultRedisScript<>(
            "local v = redis.call('HGET', KEYS[1], ARGV[1]); "
                    + "if not v then return 0 end; "
                    + "local ok, obj = pcall(cjson.decode, v); "
                    + "if not ok or type(obj) ~= 'table' then return 0 end; "
                    + "local maxTime = tonumber(ARGV[3]); "
                    + "if maxTime == nil then return 0 end; "
                    + "if obj['serverAddress'] == ARGV[2] "
                    + "and (tonumber(obj['statusChangeTime']) or 0) <= maxTime then "
                    + "return redis.call('HDEL', KEYS[1], ARGV[1]) "
                    + "end; "
                    + "return 0",
            Long.class);
    private static final DefaultRedisScript<Long> CONDITIONAL_OFFLINE_HDEL_SCRIPT = new DefaultRedisScript<>(
            "local v = redis.call('HGET', KEYS[1], ARGV[1]); "
                    + "if not v then return 0 end; "
                    + "local ok, obj = pcall(cjson.decode, v); "
                    + "if not ok or type(obj) ~= 'table' then return 0 end; "
                    + "local maxTime = tonumber(ARGV[3]); "
                    + "local actualTime = tonumber(obj['statusChangeTime']); "
                    + "if obj['serverAddress'] == ARGV[2] and actualTime ~= nil and maxTime ~= nil "
                    + "and actualTime <= maxTime then "
                    + "return redis.call('HDEL', KEYS[1], ARGV[1]) "
                    + "end; "
                    + "return 0",
            Long.class);

    private final WebSocketProperties webSocketProperties;
    private final Environment environment;
    private final StringRedisTemplate redisTemplate;
    private final Map<String, EncryptProcessor> encryptProcessors;
    @Nullable
    private final DistributedLock distributedLock;
    private final Clock clock;
    private final Object[] localLocks = createLockStripes(LOCAL_LOCK_STRIPES);

    private final ConcurrentHashMap<AuthPrincipal, WebSocketSessionWrapper> sessionMap = new ConcurrentHashMap<>();

    public WsSessionRegistry(WebSocketProperties webSocketProperties, Environment environment,
            StringRedisTemplate redisTemplate, Map<String, EncryptProcessor> encryptProcessors,
            @Nullable DistributedLock distributedLock, Clock clock) {
        this.webSocketProperties = Objects.requireNonNull(webSocketProperties, "webSocketProperties must not be null");
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.encryptProcessors = encryptProcessors == null ? Map.of() : encryptProcessors;
        this.distributedLock = distributedLock;
        this.clock = clock == null ? DateUtils.CLOCK : clock;
    }

    /**
     * 返回当前认证身份对应的本机会话包装对象
     */
    public WebSocketSessionWrapper get(AuthPrincipal authPrincipal) {
        return authPrincipal == null ? null : sessionMap.get(authPrincipal);
    }

    /**
     * 获取本机所有连接信息
     */
    public ConcurrentHashMap<AuthPrincipal, WebSocketSessionWrapper> getAll() {
        return sessionMap;
    }

    /**
     * 判断指定认证的可用连接是否在本机
     */
    public boolean isSocketSessionOn(AuthPrincipal authPrincipal) {
        if (authPrincipal == null) {
            return false;
        }
        WebSocketSessionWrapper wrapper = sessionMap.get(authPrincipal);
        return wrapper != null
                && WebSocketSessionWrapper.STATUS_ON_LINE.equals(wrapper.getStatus())
                && wrapper.getWebSocketSession() != null
                && wrapper.getWebSocketSession().isOpen();
    }

    /**
     * 清除本机缓存的会话
     */
    public void remove(AuthPrincipal authPrincipal) {
        if (authPrincipal != null) {
            sessionMap.remove(authPrincipal);
        }
    }

    /**
     * 注册会话上线并同步至 Redis 集群在线表
     */
    public void active(AuthPrincipal authPrincipal, WebSocketSession webSocketSession) throws Exception {
        Objects.requireNonNull(authPrincipal, "authPrincipal 不能为空");
        executeWithLock(authPrincipal, () -> {
            Map<String, Object> attributes = webSocketSession.getAttributes();
            Object serverIpAttr = attributes == null ? null : attributes.get(WebsocketConst.SERVER_IP);
            String serverHost = serverIpAttr == null ? null : serverIpAttr.toString();
            if (StringUtils.isBlank(serverHost)) {
                serverHost = NetUtils.getLocalHostAddress();
            }
            int port = WsNodeAddressHelper.resolvePort(environment);
            String serverAddress = serverHost + ":" + port;
            Object clientIpAttr = attributes == null ? null : attributes.get(WebsocketConst.CLIENT_REAL_IP);
            String clientAddress = clientIpAttr == null ? null : clientIpAttr.toString();
            WebSocketSessionWrapper wrapper = new WebSocketSessionWrapper(authPrincipal,
                    new ConcurrentWebSocketSessionDecorator(webSocketSession, webSocketProperties.getSendTimeLimit(),
                            webSocketProperties.getBufferSizeLimit()),
                    WebSocketSessionWrapper.STATUS_ON_LINE, false, clock.millis(), serverAddress, clientAddress);

            String redisKey = monitorRedisKey();
            String hashKey = principalHashKey(authPrincipal);
            Long written = redisTemplate.execute(CONDITIONAL_ACTIVE_HSET_SCRIPT, Collections.singletonList(redisKey),
                    hashKey, JsonUtil.asString(wrapper), String.valueOf(wrapper.getStatusChangeTime()));
            if (written != null && written > 0) {
                sessionMap.put(authPrincipal, wrapper);
            } else {
                log.warn("Redis 中已存在更新的在线会话记录，跳过覆盖并放弃本机会话登记, hashKey={}, statusChangeTime={}",
                        hashKey, wrapper.getStatusChangeTime());
            }
            return null;
        });
    }

    /**
     * 标记会话离线并从 Redis 集群在线表移除
     */
    public void inactive(AuthPrincipal authPrincipal, WebSocketSession webSocketSession) throws Exception {
        if (authPrincipal == null) {
            return;
        }
        executeWithLock(authPrincipal,
                () -> doModifyStatus(authPrincipal, WebSocketSessionWrapper.STATUS_OFF_LINE, webSocketSession));
    }

    /**
     * 修改会话状态并在离线且节点/时间戳校验通过时清理 Redis 在线记录
     */
    public boolean modifyStatus(AuthPrincipal authPrincipal, Integer status, WebSocketSession webSocketSession) {
        if (authPrincipal == null) {
            return false;
        }
        return Boolean.TRUE.equals(
                executeWithLock(authPrincipal, () -> doModifyStatus(authPrincipal, status, webSocketSession)));
    }

    private boolean doModifyStatus(AuthPrincipal authPrincipal, Integer status, WebSocketSession webSocketSession) {
        WebSocketSessionWrapper wrapper = get(authPrincipal);
        // 避免重连后旧连接的延迟下线事件误覆盖新连接
        if (wrapper != null && wrapper.getWebSocketSession() != null
                && wrapper.getWebSocketSession().getDelegate() == webSocketSession) {
            long sessionOnlineTime = wrapper.getOnlineTime() > 0
                    ? wrapper.getOnlineTime() : wrapper.getStatusChangeTime();
            wrapper.setStatus(status);
            wrapper.setStatusChangeTime(clock.millis());
            wrapper.setSync(false);

            if (!WebSocketSessionWrapper.STATUS_OFF_LINE.equals(status)) {
                sessionMap.put(authPrincipal, wrapper);
                return true;
            }
            try {
                if (StringUtils.isBlank(wrapper.getServerAddress())) {
                    return false;
                }
                String redisKey = monitorRedisKey();
                String hashKey = principalHashKey(authPrincipal);
                Long deleted = redisTemplate.execute(CONDITIONAL_OFFLINE_HDEL_SCRIPT,
                        Collections.singletonList(redisKey), hashKey, wrapper.getServerAddress(),
                        String.valueOf(sessionOnlineTime));
                return deleted != null && deleted > 0;
            } finally {
                sessionMap.remove(authPrincipal, wrapper);
            }
        }
        return false;
    }

    /**
     * 修改同步状态
     */
    public boolean modifySync(AuthPrincipal authPrincipal, boolean sync) {
        if (authPrincipal == null) {
            return false;
        }
        return Boolean.TRUE.equals(executeWithLock(authPrincipal, () -> {
            WebSocketSessionWrapper updated = sessionMap.computeIfPresent(authPrincipal, (key, wrapper) -> {
                wrapper.setSync(sync);
                return wrapper;
            });
            return updated != null;
        }));
    }

    /**
     * 从 Redis 集群在线表按认证主体查询远端会话信息（与 active/inactive 使用完全一致的 key 规则）
     */
    @Nullable
    public WebSocketSessionWrapper findRemoteSession(AuthPrincipal authPrincipal) {
        if (authPrincipal == null) {
            return null;
        }
        String hashKey = principalHashKey(authPrincipal);
        Object raw = redisTemplate.opsForHash().get(monitorRedisKey(), hashKey);
        if (!(raw instanceof String json) || StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return JsonUtil.toBean(json, WebSocketSessionWrapper.class);
        } catch (Exception e) {
            log.warn("解析 Redis 远端在线会话记录失败，返回 null, hashKey={}", hashKey, e);
            return null;
        }
    }

    /**
     * 清空指定服务节点在 Redis 中的在线记录（用于节点重启或掉线清理）
     */
    public void clearNodeSessions(String host, String port) {
        clearNodeSessions(host, port, clock.millis());
    }

    /**
     * 清空指定服务节点在 Redis 中不晚于 {@code maxStatusChangeTime} 的历史在线记录，并跳过本机当前在线会话
     */
    public void clearNodeSessions(String host, String port, long maxStatusChangeTime) {
        if (StringUtils.isAnyBlank(host, port)) {
            return;
        }
        String targetServerAddress = host + ":" + port;
        String redisKey = monitorRedisKey();
        ScanOptions scanOptions = ScanOptions.scanOptions().count(NODE_SESSION_SCAN_COUNT).build();
        Map<String, AuthPrincipal> keysToDelete = new LinkedHashMap<>();
        try (Cursor<Map.Entry<Object, Object>> cursor = redisTemplate.opsForHash().scan(redisKey, scanOptions)) {
            if (cursor == null) {
                return;
            }
            while (cursor.hasNext()) {
                Map.Entry<Object, Object> entry = cursor.next();
                Object value = entry.getValue();
                if (value instanceof String json && StringUtils.isNotBlank(json)) {
                    try {
                        WebSocketSessionWrapper wrapper = JsonUtil.toBean(json, WebSocketSessionWrapper.class);
                        if (wrapper != null && targetServerAddress.equals(wrapper.getServerAddress())
                                && wrapper.getStatusChangeTime() <= maxStatusChangeTime) {
                            if (isLocallyOnline(wrapper.getAuthPrincipal())) {
                                continue;
                            }
                            keysToDelete.put(String.valueOf(entry.getKey()), wrapper.getAuthPrincipal());
                        }
                    } catch (Exception e) {
                        log.warn("清理节点[{}]在线会话时跳过损坏记录, hashKey={}", targetServerAddress, entry.getKey(), e);
                    }
                }
            }
        }
        String maxTimeArg = String.valueOf(maxStatusChangeTime);
        for (Map.Entry<String, AuthPrincipal> entry : keysToDelete.entrySet()) {
            if (isLocallyOnline(entry.getValue())) {
                continue;
            }
            redisTemplate.execute(CONDITIONAL_HDEL_SCRIPT, Collections.singletonList(redisKey), entry.getKey(),
                    targetServerAddress, maxTimeArg);
        }
    }

    private boolean isLocallyOnline(@Nullable AuthPrincipal authPrincipal) {
        if (authPrincipal == null) {
            return false;
        }
        WebSocketSessionWrapper local = sessionMap.get(authPrincipal);
        return local != null && WebSocketSessionWrapper.STATUS_ON_LINE.equals(local.getStatus());
    }

    /**
     * 解析当前配置的加解密处理器
     */
    public EncryptProcessor resolveEncryptProcessor() {
        String beanName = webSocketProperties.getSecretBeanName();
        EncryptProcessor processor = encryptProcessors.get(beanName);
        if (processor == null) {
            throw new NoSuchBeanDefinitionException(beanName);
        }
        return processor;
    }

    /**
     * 向指定会话发送消息（按配置决定是否加密）
     */
    public WebSocketSessionWrapper sendMessage(WebSocketSessionWrapper webSocketSessionWrapper, Message<?> message) {
        Objects.requireNonNull(message, "message must not be null");
        if (webSocketSessionWrapper == null || webSocketSessionWrapper.getWebSocketSession() == null
                || !webSocketSessionWrapper.getWebSocketSession().isOpen()) {
            throw new SocketSendException("连接不可用！！");
        }
        AuthPrincipal authPrincipal = webSocketSessionWrapper.getAuthPrincipal();
        TextMessage outboundMessage;
        if (webSocketProperties.isMessageSecret()) {
            EncryptProcessor encryptProcessor = resolveEncryptProcessor();
            String cipherText = encryptProcessor.encryptMessage(message);
            if (cipherText == null) {
                throw new IllegalStateException("加密处理器返回空密文，无法发送消息");
            }
            outboundMessage = new TextMessage(cipherText);
            log.info("向[{}-{}-{}]发送加密数据，requestId={}, cmd={}, cipherLength={}",
                    authPrincipal.getLoginType(), authPrincipal.getAccessKeyId(), authPrincipal.getAuthCode(),
                    message.getRequestId(), message.getCmd(), cipherText.length());
        } else {
            outboundMessage = Message.wrapper(message);
            log.info("向[{}-{}-{}]发送数据：{}", authPrincipal.getLoginType(), authPrincipal.getAccessKeyId(),
                    authPrincipal.getAuthCode(), outboundMessage.getPayload());
        }
        try {
            webSocketSessionWrapper.getWebSocketSession().sendMessage(outboundMessage);
        } catch (IOException e) {
            log.error("socket发送数据失败", e);
            throw new SocketSendException(e);
        } catch (IllegalStateException exception) {
            log.error("websocket连接出现了不可逆转的错误，关闭连接，等待客户端重新连接。。。", exception);
            try {
                webSocketSessionWrapper.getWebSocketSession().close();
            } catch (IOException e) {
                log.error("websocket关闭连接异常！", e);
            }
            throw new SocketSendException(exception);
        }
        return webSocketSessionWrapper;
    }

    /**
     * 按认证主体发送消息
     */
    public WebSocketSessionWrapper sendMessage(AuthPrincipal authPrincipal, Message<?> message) {
        return sendMessage(get(authPrincipal), message);
    }

    /**
     * 发送数据之后关闭连接
     */
    public void sendMessageAndClose(WebSocketSessionWrapper webSocketSessionWrapper, Message<?> message) {
        try {
            sendMessage(webSocketSessionWrapper, message).getWebSocketSession().close();
        } catch (IOException e) {
            log.error("socket发送数据失败", e);
            throw new SocketSendException(e);
        }
    }

    /**
     * 按认证主体发送数据之后关闭连接
     */
    public void sendMessageAndClose(AuthPrincipal authPrincipal, Message<?> message) {
        sendMessageAndClose(get(authPrincipal), message);
    }

    /**
     * 生成主体在 Redis 集群在线表中的统一 hashKey
     */
    public static String principalHashKey(AuthPrincipal authPrincipal) {
        return MessageFormat.format(CacheKeyEnum.AUTH_PRINCIPAL_MONITOR.getTemplate(),
                authPrincipal.getLoginType(), authPrincipal.getAccessKeyId(), authPrincipal.getAuthCode());
    }

    private static String monitorRedisKey() {
        return CacheKeyEnum.AUTH_PRINCIPAL_SERVER_MONITOR.getTemplate();
    }

    private static Object[] createLockStripes(int stripes) {
        Object[] locks = new Object[stripes];
        for (int i = 0; i < stripes; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    static String buildLockPath(AuthPrincipal authPrincipal) {
        String loginType = sanitizeLockSegment(
                authPrincipal.getLoginType() == null ? "UNKNOWN" : authPrincipal.getLoginType().name());
        String accessKeyId = sanitizeLockSegment(authPrincipal.getAccessKeyId());
        String authCode = sanitizeLockSegment(authPrincipal.getAuthCode());
        return DistributedLock.formatPath(LOCK_PATH, loginType + ":" + accessKeyId + ":" + authCode);
    }

    private static String sanitizeLockSegment(String raw) {
        if (StringUtils.isBlank(raw)) {
            return "EMPTY";
        }
        String sanitized = ZK_DISALLOWED_CHARS.matcher(raw.trim()).replaceAll("").replace('/', '_');
        return StringUtils.isBlank(sanitized) ? "EMPTY" : sanitized;
    }

    private Object resolveLocalLock(AuthPrincipal authPrincipal) {
        String key = authPrincipal == null ? "" : buildLockPath(authPrincipal);
        return localLocks[Math.floorMod(key.hashCode(), localLocks.length)];
    }

    private <T> T executeWithLock(AuthPrincipal authPrincipal, DistributedLock.BusinessHandler<T> action) {
        if (distributedLock == null) {
            synchronized (resolveLocalLock(authPrincipal)) {
                return action.handle();
            }
        }
        String lockPath = buildLockPath(authPrincipal);
        return distributedLock.lockWork(lockPath, action, () -> {
            log.error("获取会话状态分布式锁失败, lockPath={}", lockPath);
            throw new IllegalStateException("获取会话状态分布式锁失败: " + lockPath);
        });
    }
}
