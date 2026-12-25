# ddf-common-websocket

> WebSocket 支撑模块。提供连接管理、握手认证、消息收发和 Session 存储能力，
> 适合需要在 Spring Boot 中集成实时推送、即时通讯等 WebSocket 能力的业务场景。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-websocket` 解决的是 **"Spring Boot 应用中实时双向通信"** 问题。

| 场景     | 典型问题                  | 模块提供的能力                                               |
|--------|-----------------------|-------------------------------------------------------|
| 服务端推送  | 订单状态变更后需即时通知客户端       | `WsMessageService.executeCmd`（`SendMode.SINGLE`）点对点推送 |
| 即时通讯   | 聊天消息需要广播给多个用户         | `WsMessageService.executeCmd`（`SendMode.ALL`）全量集群广播   |
| 在线管理后台 | 管理员需要查看当前在线连接数        | `WsSessionRegistry` 统一管理本机与集群 Session                 |
| 安全握手   | WebSocket 连接需校验 Token | `HandshakeAuth` 扩展点                                   |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-websocket</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. 最小化配置

```yaml
customize:
  websocket:
    properties:
      end-point: ddf-ws                  # WebSocket 端点路径（默认 ddf-ws）
      max-text-message-buffer-size: 8192 # 文本消息缓冲区大小
      max-binary-message-buffer-size: 8192 # 二进制消息缓冲区大小
      max-session-idle-timeout: 60000    # 会话空闲超时（毫秒）
      handshake-token-secret: false      # 握手 token 是否使用 RSA 加密
      message-secret: false              # 是否启用消息加密（boolean）
      secret-bean-name: RSAEncryptProcessor # 加解密处理器 Bean 名称（同时兼容别名 rsaEncryptProcessor）
      rsa-private-key: "..."             # RSA 私钥（开启加密时必填）
      rsa-public-key: "..."              # RSA 公钥（可选，便于调试）
      max-sync-block-millions: 600000    # 同步阻塞等待响应上限（毫秒）
```

---

## 4. 核心 API

### 4.1 客户端连接

```javascript
const token = encodeURIComponent(JSON.stringify({
    accessKeyId: 'user123',
    authCode: '000000',
    loginType: 'USER',
    currentTimeStamp: Date.now()
}));
const socket = new WebSocket(`ws://localhost:8080/ddf-ws?token=${token}`);

socket.onopen = function() {
    // 心跳保活（服务端返回 "PONG"）
    socket.send('PING');
};

socket.onmessage = function(event) {
    if (event.data === 'PONG') {
        return;
    }
    const msg = JSON.parse(event.data);
    console.log('收到消息:', msg.cmd, msg.body);
};

socket.send(JSON.stringify({
    type: 'REQUEST',
    requestId: 'req-001',
    cmd: 'CHAT',
    body: { text: 'hello' }
}));
```

### 4.2 服务端发送消息

```java
@Autowired
private WsMessageService wsMessageService;

// 单用户推送（同步阻塞等待客户端响应）
MessageRequest<Object> singleRequest = new MessageRequest<>()
        .toSingle()
        .setAccessKeyId("user123")
        .setAuthCode(AuthPrincipal.DEFAULT_AUTH_CODE)
        .setLoginType(AuthPrincipal.LoginType.USER)
        .setCmd("ORDER_STATUS_CHANGED")
        .setPayload(orderData)
        .setAsync(false)
        .setBlockMilliSeconds(5000L);
MessageResponse<Map<String, Object>> response = wsMessageService.executeCmd(singleRequest);

// 批量推送（异步）
wsMessageService.executeCmd(List.of(request1, request2));

// 广播所有在线用户（本机发送并经 Redis 转发至集群其他节点）
MessageRequest<Object> broadcastRequest = new MessageRequest<>()
        .toAll()
        .setLoginType(AuthPrincipal.LoginType.USER)
        .setCmd("BROADCAST")
        .setPayload(broadcastData);
wsMessageService.executeCmd(broadcastRequest);
```

### 4.3 Session 管理

```java
@Autowired
private WsSessionRegistry sessionRegistry;

AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("user123", AuthPrincipal.LoginType.USER);

// 获取本机当前在线连接数
int count = sessionRegistry.getAll().size();

// 判断用户在本机是否有可用在线连接
boolean onlineLocal = sessionRegistry.isSocketSessionOn(principal);

// 从 Redis 查询集群中的在线会话
WebSocketSessionWrapper remote = sessionRegistry.findRemoteSession(principal);

// 发送消息并关闭指定用户的连接
sessionRegistry.sendMessageAndClose(principal, Message.echo("连接即将关闭"));
```

---

## 5. 进阶用法 / 扩展点

### 5.1 握手认证

实现 `HandshakeAuth#validPrincipal` 接口，在 WebSocket 握手阶段校验用户身份并返回 `AuthPrincipal`：

```java
@Component
public class TokenHandshakeAuth implements HandshakeAuth {
    @Override
    public AuthPrincipal validPrincipal(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler wsHandler, Map<String, Object> attributes, HandshakeParam handshakeParam) {
        if (handshakeParam == null || !tokenService.validate(handshakeParam)) {
            return null;
        }
        return AuthPrincipal.buildChannelPrincipal(
                handshakeParam.getAccessKeyId(), handshakeParam.getAuthCode(), handshakeParam.getLoginType());
    }
}
```

### 5.2 自定义消息处理器

实现 `HandlerMessageService#handlerMessage` 接管入站消息处理（默认实现通过 `@ConditionalOnMissingBean` 自动退让），或按指令码注册 `CmdStrategy` Bean 由默认 `CmdDispatcher` 分发：

```java
@Component
public class CustomHandlerMessageService implements HandlerMessageService {
    @Override
    public void handlerMessage(AuthPrincipal authPrincipal, WebSocketSessionWrapper session,
            TextMessage textMessage) {
        // 自定义入站消息处理逻辑
        chatService.process(authPrincipal, textMessage.getPayload());
    }
}
```

### 5.3 连接生命周期监听

实现 `WebSocketHandlerListener` 监听连接打开、二进制消息、Pong、异常与关闭事件：

```java
@Component
public class ConnectionListener implements WebSocketHandlerListener {
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        log.info("用户上线: {}", session.getPrincipal());
    }

    @Override
    public void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
    }

    @Override
    public void handlePongMessage(WebSocketSession session, PongMessage message) {
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("连接传输异常: {}", session.getPrincipal(), exception);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        log.info("用户离线: {}, status={}", session.getPrincipal(), status);
    }
}
```

---

## 6. 与其他模块协作

| 模块                            | 协作方式                                                          |
|-------------------------------|---------------------------------------------------------------|
| `ddf-common-redis`            | 集群在线状态 Hash 表与 Redis Pub/Sub（`redirect_cmd`、`return_message`） |
| `ddf-common-distributed-lock` | 跨节点上下线状态同步时的可选分布式锁                                            |
| `ddf-common-core`             | JSON 序列化、线程池等基础支撑                                             |

---

## 7. FAQ

**Q1：集群部署时消息如何路由与广播到所有节点？**
`WsMessageService#executeCmd` 在 `SendMode.ALL` 模式下会先向本机在线会话广播，再发布到 Redis Pub/Sub 的 `redirect_cmd` 主题，由各节点 `RedirectCmdListener` 异步执行本地推送；`SendMode.SINGLE` 则通过 `WsSessionRegistry#findRemoteSession` 定位连接所在节点并经 `redirect_cmd` 转发，同步响应通过 `return_message` 主题回传。

**Q2：生产环境如何控制 WebSocket 跨域来源（CORS）？**
当前 `WebSocketConfig` 默认配置了 `.setAllowedOrigins("*")`；生产环境建议在网关层校验 `Origin` 头，或自定义 `WebSocketConfigurer` 限定允许的具体域名，防止跨站 WebSocket 劫持（CSWSH）。

**Q3：消息加密是必需的吗？**
不是。`message-secret`（boolean）与 `handshake-token-secret`（boolean）默认关闭；需要加密传输时开启并配置 `rsa-private-key`（或通过 `secret-bean-name` 指定自定义 `EncryptProcessor`）。

**Q4：如何保持长连接？**
建议客户端周期性发送文本 `"PING"`（服务端回复 `"PONG"`），服务端通过 `customize.websocket.properties.max-session-idle-timeout` 控制空闲超时回收。

---

## 8. 参考

- 源码：`WebSocketConfig`、`WsMessageServiceImpl`、`WsSessionRegistry`、`CmdDispatcher`、`PendingRequestTracker`
- Spring WebSocket 文档：https://docs.spring.io/spring-framework/reference/web/websocket.html
