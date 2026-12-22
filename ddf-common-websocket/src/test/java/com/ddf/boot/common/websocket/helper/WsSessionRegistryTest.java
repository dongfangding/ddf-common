package com.ddf.boot.common.websocket.helper;

import com.ddf.boot.common.api.util.JsonUtil;
import com.ddf.boot.common.api.util.NetUtils;
import com.ddf.boot.common.lock.DistributedLock;
import com.ddf.boot.common.websocket.constant.WebsocketConst;
import com.ddf.boot.common.websocket.enumu.CacheKeyEnum;
import com.ddf.boot.common.websocket.exception.SocketSendException;
import com.ddf.boot.common.websocket.interceptor.EncryptProcessor;
import com.ddf.boot.common.websocket.interceptor.RSAEncryptProcessor;
import com.ddf.boot.common.websocket.model.AuthPrincipal;
import com.ddf.boot.common.websocket.model.Message;
import com.ddf.boot.common.websocket.model.WebSocketSessionWrapper;
import com.ddf.boot.common.websocket.properties.WebSocketProperties;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link WsSessionRegistry} 纯内存行为测试：
 * 验证上线原子 Lua 写入与远端查询 key 一致性、跨节点重连时间戳保护、sessionMap 泄漏修复、
 * 按节点定向清理以及消息加密发送异常边界。
 */
class WsSessionRegistryTest {

    @Test
    @SuppressWarnings("unchecked")
    void shouldPersistFindClearByNodeAndRemoveOfflineWrapperFromSessionMap() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        AtomicLong nowMillis = new AtomicLong(1_700_000_000_000L);
        Clock mutableClock = mutableClock(nowMillis);

        WsSessionRegistry node1Old = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, mutableClock);
        WsSessionRegistry node2 = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, mutableClock);

        AuthPrincipal principalA = AuthPrincipal.buildChannelPrincipal("dev-1", "000000", AuthPrincipal.LoginType.DEVICE);
        WebSocketSession sessionA = mockSession("10.0.0.1", "192.168.1.10");
        node1Old.active(principalA, sessionA);

        // 1. active 写入与 findRemoteSession 查询必须完全命中同一 hashKey
        WebSocketSessionWrapper remote = node1Old.findRemoteSession(principalA);
        assertThat(remote).isNotNull();
        assertThat(remote.getServerAddress()).isEqualTo("10.0.0.1:8080");
        assertThat(remote.getStatus()).isEqualTo(WebSocketSessionWrapper.STATUS_ON_LINE);
        assertThat(node1Old.isSocketSessionOn(principalA)).isTrue();

        // 2. 另一节点注册设备 B；重启后的节点 1（空本地 sessionMap）执行 clearNodeSessions("10.0.0.1", "8080") 只清节点 1，不误删节点 2
        AuthPrincipal principalB = AuthPrincipal.buildChannelPrincipal("dev-2", "000000", AuthPrincipal.LoginType.DEVICE);
        WebSocketSession sessionB = mockSession("10.0.0.2", "192.168.1.20");
        nowMillis.addAndGet(1000);
        node2.active(principalB, sessionB);

        WsSessionRegistry node1Restarted = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, mutableClock);
        node1Restarted.clearNodeSessions("10.0.0.1", "8080", nowMillis.get());
        assertThat(node1Restarted.findRemoteSession(principalA)).isNull();
        assertThat(node2.findRemoteSession(principalB)).isNotNull();

        // 3. inactive 删除节点 2 的设备 B 的 Redis 记录，并从本地 sessionMap 移除防止内存泄漏
        WebSocketSessionWrapper beforeOffline = node2.get(principalB);
        long expectedOnlineTime = beforeOffline.getOnlineTime();
        nowMillis.addAndGet(1000);
        node2.inactive(principalB, sessionB);
        assertThat(node2.findRemoteSession(principalB)).isNull();
        assertThat(node2.get(principalB)).isNull();
        assertThat(node2.isSocketSessionOn(principalB)).isFalse();
        assertThat(beforeOffline.getStatus()).isEqualTo(WebSocketSessionWrapper.STATUS_OFF_LINE);
        assertThat(beforeOffline.getOnlineTime()).isEqualTo(expectedOnlineTime);
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldCheckOpenAndStatusInIsSocketSessionOnAndPreserveOnlineTimeAcrossModifyAndDoubleInactive()
            throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        AtomicLong nowMillis = new AtomicLong(1_000L);
        WsSessionRegistry registry = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, mutableClock(nowMillis));

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-leak", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WebSocketSession session = mockSession("10.0.0.1", "192.168.1.10");
        registry.active(principal, session);
        assertThat(registry.isSocketSessionOn(principal)).isTrue();

        // 连接底层关闭时 isSocketSessionOn 必须返回 false
        when(session.isOpen()).thenReturn(false);
        assertThat(registry.isSocketSessionOn(principal)).isFalse();
        when(session.isOpen()).thenReturn(true);
        assertThat(registry.isSocketSessionOn(principal)).isTrue();

        // modifyStatus(STATUS_ON_LINE) 更新 statusChangeTime 但不破坏原始 onlineTime
        WebSocketSessionWrapper wrapper = registry.get(principal);
        nowMillis.set(2_000L);
        assertThat(registry.modifyStatus(principal, WebSocketSessionWrapper.STATUS_ON_LINE, session)).isTrue();
        assertThat(wrapper.getOnlineTime()).isEqualTo(1_000L);
        assertThat(wrapper.getStatusChangeTime()).isEqualTo(2_000L);

        // 模拟同节点在 t=1500 已重连更新 Redis（statusChangeTime=1500），老连接于 t=3000 离线应使用 onlineTime=1000，不误删 t=1500
        String hashKey = WsSessionRegistry.principalHashKey(principal);
        WebSocketSessionWrapper newerSameNode = new WebSocketSessionWrapper(principal, null,
                WebSocketSessionWrapper.STATUS_ON_LINE, false, 1_500L, "10.0.0.1:8080", "192.168.1.11");
        redisHash.put(hashKey, JsonUtil.asString(newerSameNode));

        nowMillis.set(3_000L);
        registry.inactive(principal, session);
        assertThat(registry.get(principal)).isNull();
        assertThat(registry.findRemoteSession(principal)).isNotNull();
        assertThat(registry.findRemoteSession(principal).getStatusChangeTime()).isEqualTo(1_500L);

        // 重复 inactive 应安全幂等
        nowMillis.set(4_000L);
        registry.inactive(principal, session);
        assertThat(registry.findRemoteSession(principal).getStatusChangeTime()).isEqualTo(1_500L);
    }

    @Test
    void shouldSkipLocallyOnlineAndPostStartupSessionsDuringClearNodeSessions() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        AtomicLong nowMillis = new AtomicLong(1_000L);
        WsSessionRegistry restartedNode = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, mutableClock(nowMillis));

        AuthPrincipal staleP = AuthPrincipal.buildChannelPrincipal("dev-stale", "000000", AuthPrincipal.LoginType.DEVICE);
        AuthPrincipal localOnlineP = AuthPrincipal.buildChannelPrincipal("dev-local-online", "000000",
                AuthPrincipal.LoginType.DEVICE);
        AuthPrincipal postStartupP = AuthPrincipal.buildChannelPrincipal("dev-post-startup", "000000",
                AuthPrincipal.LoginType.DEVICE);
        AuthPrincipal otherNodeP = AuthPrincipal.buildChannelPrincipal("dev-other-node", "000000",
                AuthPrincipal.LoginType.DEVICE);

        // 1. 历史残留（t=1000 <= startup=2000，不在本机 sessionMap）-> 应被清理
        redisHash.put(WsSessionRegistry.principalHashKey(staleP), JsonUtil.asString(
                new WebSocketSessionWrapper(staleP, null, WebSocketSessionWrapper.STATUS_ON_LINE, false, 1_000L,
                        "10.0.0.1:8080", "192.168.1.1")));
        // 2. 本机已上线会话（即使 t=1500 <= startup=2000）-> 本机 sessionMap STATUS_ON_LINE 必须跳过
        nowMillis.set(1_500L);
        restartedNode.active(localOnlineP, mockSession("10.0.0.1", "192.168.1.2"));
        // 3. 启动后新连接（t=2500 > startup=2000）-> 即使不在本机 sessionMap 也因时间戳新于 startupMillis 被保护
        redisHash.put(WsSessionRegistry.principalHashKey(postStartupP), JsonUtil.asString(
                new WebSocketSessionWrapper(postStartupP, null, WebSocketSessionWrapper.STATUS_ON_LINE, false, 2_500L,
                        "10.0.0.1:8080", "192.168.1.3")));
        // 4. 其他节点记录 -> 保留
        redisHash.put(WsSessionRegistry.principalHashKey(otherNodeP), JsonUtil.asString(
                new WebSocketSessionWrapper(otherNodeP, null, WebSocketSessionWrapper.STATUS_ON_LINE, false, 1_000L,
                        "10.0.0.2:8080", "192.168.1.4")));
        // 5. 损坏 JSON -> 跳过不抛异常
        redisHash.put("corrupted-hash-key", "{not-valid-json");

        restartedNode.clearNodeSessions("10.0.0.1", "8080", 2_000L);

        assertThat(restartedNode.findRemoteSession(staleP)).isNull();
        assertThat(restartedNode.findRemoteSession(localOnlineP)).isNotNull();
        assertThat(restartedNode.findRemoteSession(postStartupP)).isNotNull();
        assertThat(restartedNode.findRemoteSession(otherNodeP)).isNotNull();
        assertThat(redisHash).containsKey("corrupted-hash-key");

        // 确认 CONDITIONAL_HDEL_SCRIPT 使用 pcall(cjson.decode, v) 与 serverAddress/statusChangeTime 精确比较
        Field scriptField = WsSessionRegistry.class.getDeclaredField("CONDITIONAL_HDEL_SCRIPT");
        scriptField.setAccessible(true);
        DefaultRedisScript<?> script = (DefaultRedisScript<?>) scriptField.get(null);
        assertThat(script.getScriptAsString())
                .contains("pcall(cjson.decode, v)")
                .contains("obj['serverAddress'] == ARGV[2]")
                .contains("statusChangeTime");
    }

    @Test
    void shouldNotRetainLocalSessionWhenAtomicActiveScriptRejectsStaleOrThrows() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-race", "000000",
                AuthPrincipal.LoginType.DEVICE);
        // Redis 中已存在更新的 t=5000 记录
        redisHash.put(WsSessionRegistry.principalHashKey(principal), JsonUtil.asString(
                new WebSocketSessionWrapper(principal, null, WebSocketSessionWrapper.STATUS_ON_LINE, false, 5_000L,
                        "10.0.0.2:8080", "192.168.1.9")));

        WsSessionRegistry staleNode = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, Clock.fixed(Instant.ofEpochMilli(3_000L), ZoneOffset.UTC));
        staleNode.active(principal, mockSession("10.0.0.1", "192.168.1.1"));

        // Redis 返回 0（拒绝覆盖）时，不得写入本地 sessionMap，且 Redis 保留 t=5000 记录
        assertThat(staleNode.get(principal)).isNull();
        assertThat(staleNode.findRemoteSession(principal).getServerAddress()).isEqualTo("10.0.0.2:8080");

        // Redis 写入抛异常时，也不得在本地 sessionMap 留脏数据
        StringRedisTemplate failingRedis = mock(StringRedisTemplate.class);
        when(failingRedis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RuntimeException("redis unavailable"));
        WsSessionRegistry failingRegistry = new WsSessionRegistry(new WebSocketProperties(), env, failingRedis,
                Map.of(), null, Clock.fixed(Instant.ofEpochMilli(6_000L), ZoneOffset.UTC));
        assertThatThrownBy(() -> failingRegistry.active(principal, mockSession("10.0.0.1", "192.168.1.1")))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("redis unavailable");
        assertThat(failingRegistry.get(principal)).isNull();
    }

    @Test
    void shouldDeclareStatusSyncAndStatusChangeTimeAsVolatileOnWrapper() throws Exception {
        assertThat(Modifier.isVolatile(WebSocketSessionWrapper.class.getDeclaredField("status").getModifiers()))
                .isTrue();
        assertThat(Modifier.isVolatile(WebSocketSessionWrapper.class.getDeclaredField("sync").getModifiers()))
                .isTrue();
        assertThat(Modifier.isVolatile(
                WebSocketSessionWrapper.class.getDeclaredField("statusChangeTime").getModifiers())).isTrue();
    }

    @Test
    void shouldEncryptOutboundMessageAndNotCloseHealthySessionWhenEncryptConfigFails() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        WebSocketProperties props = new WebSocketProperties();
        props.setMessageSecret(true);
        props.setSecretBeanName("customEncrypt");

        EncryptProcessor encryptProcessor = new EncryptProcessor() {
            @Override
            public <T> String encryptMessage(Message<T> message) {
                return "CIPHER:" + message.getCmd();
            }
        };

        WsSessionRegistry registry = new WsSessionRegistry(props, env, redisTemplate,
                Map.of("customEncrypt", encryptProcessor), null,
                Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("u1", "000000", AuthPrincipal.LoginType.USER);
        WebSocketSession session = mockSession("127.0.0.1", "127.0.0.1");
        registry.active(principal, session);

        registry.sendMessage(principal, Message.request("PING_TEST", "app", "hello"));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(captor.capture());
        assertThat(captor.getValue().getPayload()).isEqualTo("CIPHER:PING_TEST");

        // 1. RSA 密钥缺失抛出 IllegalStateException 时，绝不可关闭健康连接
        WebSocketProperties missingRsaProps = new WebSocketProperties();
        missingRsaProps.setMessageSecret(true);
        RSAEncryptProcessor rsaProcessor = new RSAEncryptProcessor(missingRsaProps);
        WsSessionRegistry missingKeyRegistry = new WsSessionRegistry(missingRsaProps, env, redisTemplate,
                Map.of("RSAEncryptProcessor", rsaProcessor), null,
                Clock.fixed(Instant.ofEpochMilli(2000L), ZoneOffset.UTC));
        WebSocketSession healthySession = mockSession("127.0.0.1", "127.0.0.1");
        missingKeyRegistry.active(principal, healthySession);

        assertThatThrownBy(() -> missingKeyRegistry.sendMessage(principal, Message.request("CMD_SEC", "app", "data")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RSA");
        verify(healthySession, never()).close();

        // 2. 加密处理器返回 null 密文时，显式抛出 IllegalStateException 且不关闭健康连接
        WebSocketProperties nullCipherProps = new WebSocketProperties();
        nullCipherProps.setMessageSecret(true);
        nullCipherProps.setSecretBeanName("nullEncrypt");
        EncryptProcessor nullCipherProcessor = new EncryptProcessor() {
            @Override
            public <T> String encryptMessage(Message<T> message) {
                return null;
            }
        };
        WsSessionRegistry nullCipherRegistry = new WsSessionRegistry(nullCipherProps, env, redisTemplate,
                Map.of("nullEncrypt", nullCipherProcessor), null,
                Clock.fixed(Instant.ofEpochMilli(3000L), ZoneOffset.UTC));
        WebSocketSession healthySession2 = mockSession("127.0.0.1", "127.0.0.1");
        nullCipherRegistry.active(principal, healthySession2);

        assertThatThrownBy(() -> nullCipherRegistry.sendMessage(principal, Message.request("CMD_NULL", "app", "data")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("空密文");
        verify(healthySession2, never()).close();

        // 3. 底层 webSocketSession.sendMessage 自身抛出 IllegalStateException 时，应关闭受损连接并抛出 SocketSendException
        WebSocketProperties plainProps = new WebSocketProperties();
        WsSessionRegistry plainRegistry = new WsSessionRegistry(plainProps, env, redisTemplate, Map.of(), null,
                Clock.fixed(Instant.ofEpochMilli(4000L), ZoneOffset.UTC));
        WebSocketSession brokenSession = mockSession("127.0.0.1", "127.0.0.1");
        doThrow(new IllegalStateException("TEXT_PARTIAL_WRITING")).when(brokenSession)
                .sendMessage(any(TextMessage.class));
        plainRegistry.active(principal, brokenSession);

        assertThatThrownBy(() -> plainRegistry.sendMessage(principal, Message.request("CMD_BROKEN", "app", "data")))
                .isInstanceOf(SocketSendException.class);
        verify(brokenSession).close();
    }

    @Test
    void shouldRejectNullMessageInSendMessage() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        WsSessionRegistry registry = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate,
                Map.of(), null, Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));
        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("u-null", "000000", AuthPrincipal.LoginType.USER);
        WebSocketSession session = mockSession("127.0.0.1", "127.0.0.1");
        registry.active(principal, session);

        assertThatThrownBy(() -> registry.sendMessage(principal, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("message must not be null");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldNotDeleteRedisRecordWhenModifyStatusOnlineOrCrossNodeReconnected() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");
        AtomicLong nowMillis = new AtomicLong(1_000L);
        Clock mutableClock = mutableClock(nowMillis);

        WsSessionRegistry nodeA = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, mutableClock);
        WsSessionRegistry nodeB = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate, Map.of(),
                null, mutableClock);

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-cross", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WebSocketSession sessionOnNodeA = mockSession("10.0.0.1", "192.168.1.10");
        WebSocketSession sessionOnNodeB = mockSession("10.0.0.2", "192.168.1.10");

        // t1=1000: 节点 A 上线
        nodeA.active(principal, sessionOnNodeA);
        // 传入 STATUS_ON_LINE 时不应删除 Redis 在线记录
        assertThat(nodeA.modifyStatus(principal, WebSocketSessionWrapper.STATUS_ON_LINE, sessionOnNodeA)).isTrue();
        assertThat(nodeA.findRemoteSession(principal)).isNotNull();

        // t2=2000: 设备快速重连到节点 B，覆盖 Redis 在线记录
        nowMillis.set(2_000L);
        nodeB.active(principal, sessionOnNodeB);

        // t3=3000: 节点 A 延迟收到旧会话下线，走原子 Lua 脚本条件校验，绝不可误删节点 B 的在线记录
        nowMillis.set(3_000L);
        nodeA.inactive(principal, sessionOnNodeA);

        WebSocketSessionWrapper remote = nodeB.findRemoteSession(principal);
        assertThat(remote).isNotNull();
        assertThat(remote.getServerAddress()).isEqualTo("10.0.0.2:8080");
        assertThat(remote.getStatusChangeTime()).isEqualTo(2_000L);
        verify(redisTemplate.opsForHash(), never()).delete(eq(CacheKeyEnum.AUTH_PRINCIPAL_SERVER_MONITOR.getTemplate()),
                any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSkipCorruptedRecordsAndProtectReconnectedSessionDuringClearNodeSessions() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");

        // 模拟旧节点写入 p1、p2，新重启节点（空 sessionMap）执行清理
        WsSessionRegistry oldNode = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate,
                Map.of(), null, Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));
        AuthPrincipal p1 = AuthPrincipal.buildChannelPrincipal("dev-clean", "000000", AuthPrincipal.LoginType.DEVICE);
        AuthPrincipal p2 = AuthPrincipal.buildChannelPrincipal("dev-reconnected", "000000",
                AuthPrincipal.LoginType.DEVICE);
        oldNode.active(p1, mockSession("10.0.0.1", "192.168.1.1"));
        oldNode.active(p2, mockSession("10.0.0.1", "192.168.1.2"));
        redisHash.put("corrupted-hash-key", "{not-valid-json");

        String monitorKey = CacheKeyEnum.AUTH_PRINCIPAL_SERVER_MONITOR.getTemplate();
        HashOperations<String, Object, Object> hashOps = redisTemplate.opsForHash();
        // 模拟 HSCAN 扫描出 p1、p2 与损坏记录，但在执行条件删除前 p2 已重连到 10.0.0.2:8080
        when(hashOps.scan(eq(monitorKey), any(ScanOptions.class))).thenAnswer(inv -> {
            ScanOptions options = inv.getArgument(1);
            assertThat(options.getCount()).isEqualTo(200L);
            Iterator<Map.Entry<Object, Object>> it = new HashMap<>(redisHash).entrySet().iterator();
            Cursor<Map.Entry<Object, Object>> cursor = mock(Cursor.class);
            when(cursor.hasNext()).thenAnswer(i -> it.hasNext());
            when(cursor.next()).thenAnswer(i -> {
                Map.Entry<Object, Object> next = it.next();
                if (WsSessionRegistry.principalHashKey(p2).equals(next.getKey())) {
                    String oldJson = (String) next.getValue();
                    redisHash.put(next.getKey(), oldJson.replace("10.0.0.1:8080", "10.0.0.2:8080"));
                }
                return next;
            });
            return cursor;
        });

        WsSessionRegistry restartedNode = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate,
                Map.of(), null, Clock.fixed(Instant.ofEpochMilli(2000L), ZoneOffset.UTC));
        restartedNode.clearNodeSessions("10.0.0.1", "8080");

        assertThat(restartedNode.findRemoteSession(p1)).isNull();
        assertThat(restartedNode.findRemoteSession(p2)).isNotNull();
        assertThat(restartedNode.findRemoteSession(p2).getServerAddress()).isEqualTo("10.0.0.2:8080");
        assertThat(redisHash).containsKey("corrupted-hash-key");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSerializeConcurrentOperationsPerPrincipalWhenDistributedLockIsNull() throws Exception {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        AtomicInteger activeInCriticalSection = new AtomicInteger(0);
        AtomicInteger maxConcurrency = new AtomicInteger(0);
        CountDownLatch enteredFirst = new CountDownLatch(1);

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenAnswer(inv -> {
            int current = activeInCriticalSection.incrementAndGet();
            maxConcurrency.accumulateAndGet(current, Math::max);
            enteredFirst.countDown();
            Thread.sleep(60L);
            activeInCriticalSection.decrementAndGet();
            return 1L;
        });

        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8080");
        WsSessionRegistry registry = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate,
                Map.of(), null, Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-lock", "000000",
                AuthPrincipal.LoginType.DEVICE);
        WebSocketSession s1 = mockSession("10.0.0.1", "192.168.1.1");
        WebSocketSession s2 = mockSession("10.0.0.1", "192.168.1.2");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                try {
                    registry.active(principal, s1);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            assertThat(enteredFirst.await(2, TimeUnit.SECONDS)).isTrue();
            Future<?> f2 = pool.submit(() -> {
                try {
                    registry.active(principal, s2);
                    registry.modifySync(principal, true);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            f1.get(5, TimeUnit.SECONDS);
            f2.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(maxConcurrency.get()).isEqualTo(1);
        assertThat(registry.get(principal).isSync()).isTrue();
    }

    @Test
    void shouldFallbackServerIpAndPortWhenMissingAndSelfHealCorruptedRecord() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);

        // 缺失 server.port 时自动回退 8080，不抛 NPE
        WsSessionRegistry registry = new WsSessionRegistry(new WebSocketProperties(), new MockEnvironment(),
                redisTemplate, Map.of(), null, Clock.fixed(Instant.ofEpochMilli(2000L), ZoneOffset.UTC));

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev-heal", "000000",
                AuthPrincipal.LoginType.DEVICE);
        redisHash.put(WsSessionRegistry.principalHashKey(principal), "{corrupted-json");

        // findRemoteSession 捕获反序列化异常并返回 null
        assertThat(registry.findRemoteSession(principal)).isNull();

        // SERVER_IP 为空白时回退本机 IP，并由原子 Lua 脚本直接覆盖损坏记录实现自愈
        WebSocketSession sessionWithBlankIp = mockSession("   ", "192.168.1.9");
        registry.active(principal, sessionWithBlankIp);

        WebSocketSessionWrapper healed = registry.findRemoteSession(principal);
        assertThat(healed).isNotNull();
        assertThat(healed.getServerAddress()).isEqualTo(NetUtils.getLocalHostAddress() + ":8080");
        assertThat(registry.get(principal)).isNotNull();
    }

    @Test
    void shouldRejectNullAuthPrincipalSanitizeZkControlCharsInLockPathAndThrowWhenLockAcquireFails() throws Exception {
        Map<Object, Object> redisHash = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mockRedisWithLuaScripts(redisHash);
        MockEnvironment env = new MockEnvironment().withProperty("server.port", "8082");

        DistributedLock distributedLock = mock(DistributedLock.class);
        WsSessionRegistry registry = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate,
                Map.of(), distributedLock, Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));

        WebSocketSession session = mockSession("10.0.0.1", "127.0.0.1");
        assertThatThrownBy(() -> registry.active(null, session))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("authPrincipal 不能为空");

        AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("dev/1\u0000\u001F\u007F\u009F/a", "code/2",
                AuthPrincipal.LoginType.DEVICE);
        when(distributedLock.lockWork(anyString(), any(), any())).thenAnswer(inv -> {
            String lockPath = inv.getArgument(0);
            DistributedLock.BusinessHandler<?> successHandler = inv.getArgument(1);
            DistributedLock.BusinessHandler<?> failureHandler = inv.getArgument(2);
            assertThat(lockPath).isEqualTo("/online_status/DEVICE:dev_1_a:code_2");
            assertThat(failureHandler).isNotNull();
            return successHandler.handle();
        });
        registry.active(principal, session);
        assertThat(registry.get(principal)).isNotNull();

        // 仅含控制字符的 segment 应回退为 EMPTY
        AuthPrincipal controlOnly = AuthPrincipal.buildChannelPrincipal("\u0001\u007F", "\u0000",
                AuthPrincipal.LoginType.USER);
        assertThat(WsSessionRegistry.buildLockPath(controlOnly)).isEqualTo("/online_status/USER:EMPTY:EMPTY");

        // 模拟抢锁失败触发 failureHandler，必须抛出 RuntimeException 而非静默跳过
        DistributedLock failingLock = mock(DistributedLock.class);
        when(failingLock.lockWork(anyString(), any(), any())).thenAnswer(inv -> {
            DistributedLock.BusinessHandler<?> failureHandler = inv.getArgument(2);
            return failureHandler.handle();
        });
        WsSessionRegistry failingRegistry = new WsSessionRegistry(new WebSocketProperties(), env, redisTemplate,
                Map.of(), failingLock, Clock.fixed(Instant.ofEpochMilli(1000L), ZoneOffset.UTC));
        assertThatThrownBy(() -> failingRegistry.active(principal, session))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("获取会话状态分布式锁失败");
    }

    @SuppressWarnings("unchecked")
    private StringRedisTemplate mockRedisWithLuaScripts(Map<Object, Object> redisHash) {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        String monitorKey = CacheKeyEnum.AUTH_PRINCIPAL_SERVER_MONITOR.getTemplate();

        when(hashOps.get(eq(monitorKey), any())).thenAnswer(inv -> redisHash.get(inv.getArgument(1)));
        when(hashOps.scan(eq(monitorKey), any(ScanOptions.class))).thenAnswer(inv -> {
            Iterator<Map.Entry<Object, Object>> it = new HashMap<>(redisHash).entrySet().iterator();
            Cursor<Map.Entry<Object, Object>> cursor = mock(Cursor.class);
            when(cursor.hasNext()).thenAnswer(i -> it.hasNext());
            when(cursor.next()).thenAnswer(i -> it.next());
            return cursor;
        });

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenAnswer(inv -> {
            RedisScript<?> script = inv.getArgument(0);
            List<String> keys = inv.getArgument(1);
            assertThat(keys).containsExactly(monitorKey);
            String lua = script.getScriptAsString();
            String hashKey = inv.getArgument(2);
            if (lua.contains("HSET")) {
                String newJson = inv.getArgument(3);
                long newTime = Long.parseLong(inv.getArgument(4));
                Object current = redisHash.get(hashKey);
                if (!(current instanceof String existingJson)) {
                    redisHash.put(hashKey, newJson);
                    return 1L;
                }
                try {
                    WebSocketSessionWrapper existing = JsonUtil.toBean(existingJson, WebSocketSessionWrapper.class);
                    if (existing == null || existing.getStatusChangeTime() <= newTime) {
                        redisHash.put(hashKey, newJson);
                        return 1L;
                    }
                    return 0L;
                } catch (Exception corrupted) {
                    redisHash.put(hashKey, newJson);
                    return 1L;
                }
            } else {
                String expectedServerAddress = inv.getArgument(3);
                long maxTime = Long.parseLong(inv.getArgument(4));
                Object current = redisHash.get(hashKey);
                if (!(current instanceof String existingJson)) {
                    return 0L;
                }
                try {
                    WebSocketSessionWrapper existing = JsonUtil.toBean(existingJson, WebSocketSessionWrapper.class);
                    if (existing != null && expectedServerAddress.equals(existing.getServerAddress())
                            && existing.getStatusChangeTime() <= maxTime) {
                        redisHash.remove(hashKey);
                        return 1L;
                    }
                } catch (Exception ignored) {
                    return 0L;
                }
                return 0L;
            }
        });
        return redisTemplate;
    }

    private Clock mutableClock(AtomicLong nowMillis) {
        return new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(nowMillis.get());
            }
        };
    }

    private WebSocketSession mockSession(String serverIp, String clientIp) {
        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(WebsocketConst.SERVER_IP, serverIp);
        attrs.put(WebsocketConst.CLIENT_REAL_IP, clientIp);
        when(session.getAttributes()).thenReturn(attrs);
        when(session.isOpen()).thenReturn(true);
        when(session.getId()).thenReturn("sid-" + serverIp);
        return session;
    }
}
