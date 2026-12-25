# ddf-common-websocket

> WebSocket support module. Provides connection management, handshake authentication, message sending/receiving, and session storage — suitable for real-time push, instant messaging, and other WebSocket scenarios in Spring Boot applications.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-websocket` solves the **"real-time bidirectional communication in Spring Boot"** problem.

| Scenario               | Typical Problem                                       | What the Module Provides                                              |
|------------------------|-------------------------------------------------------|-----------------------------------------------------------------------|
| Server-side push       | Order status changes need to notify clients instantly | `WsMessageService.executeCmd` (`SendMode.SINGLE`) point-to-point push |
| Instant messaging      | Chat messages need to be broadcast to multiple users  | `WsMessageService.executeCmd` (`SendMode.ALL`) cluster-wide broadcast |
| Online admin dashboard | Admin needs to see current online connection count    | `WsSessionRegistry` for local + cluster session management            |
| Secure handshake       | WebSocket connections need token validation           | `HandshakeAuth` extension point                                       |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-websocket</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. Minimum Configuration

```yaml
customize:
  websocket:
    properties:
      end-point: ddf-ws                  # WebSocket endpoint path (default: ddf-ws)
      max-text-message-buffer-size: 8192 # Text message buffer size
      max-binary-message-buffer-size: 8192 # Binary message buffer size
      max-session-idle-timeout: 60000    # Session idle timeout in milliseconds
      handshake-token-secret: false      # Encrypt handshake token with RSA
      message-secret: false              # Enable message encryption (boolean)
      secret-bean-name: RSAEncryptProcessor # EncryptProcessor bean name (alias: rsaEncryptProcessor)
      rsa-private-key: "..."             # RSA private key (required when encryption is enabled)
      rsa-public-key: "..."              # RSA public key (optional, for debugging)
      max-sync-block-millions: 600000    # Max synchronous wait timeout in milliseconds
```

---

## 4. Core API

### 4.1 Client connection

```javascript
const token = encodeURIComponent(JSON.stringify({
    accessKeyId: 'user123',
    authCode: '000000',
    loginType: 'USER',
    currentTimeStamp: Date.now()
}));
const socket = new WebSocket(`ws://localhost:8080/ddf-ws?token=${token}`);

socket.onopen = function() {
    // Heartbeat (server responds with "PONG")
    socket.send('PING');
};

socket.onmessage = function(event) {
    if (event.data === 'PONG') {
        return;
    }
    const msg = JSON.parse(event.data);
    console.log('Received:', msg.cmd, msg.body);
};

socket.send(JSON.stringify({
    type: 'REQUEST',
    requestId: 'req-001',
    cmd: 'CHAT',
    body: { text: 'hello' }
}));
```

### 4.2 Server-side message sending

```java
@Autowired
private WsMessageService wsMessageService;

// Single user push (synchronous wait for client response)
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

// Batch push (asynchronous)
wsMessageService.executeCmd(List.of(request1, request2));

// Broadcast to all online users across the cluster
MessageRequest<Object> broadcastRequest = new MessageRequest<>()
        .toAll()
        .setLoginType(AuthPrincipal.LoginType.USER)
        .setCmd("BROADCAST")
        .setPayload(broadcastData);
wsMessageService.executeCmd(broadcastRequest);
```

### 4.3 Session management

```java
@Autowired
private WsSessionRegistry sessionRegistry;

AuthPrincipal principal = AuthPrincipal.buildChannelPrincipal("user123", AuthPrincipal.LoginType.USER);

// Get current local online connection count
int count = sessionRegistry.getAll().size();

// Check if user has an open online session on the local node
boolean onlineLocal = sessionRegistry.isSocketSessionOn(principal);

// Query cluster-wide online session from Redis
WebSocketSessionWrapper remote = sessionRegistry.findRemoteSession(principal);

// Send a final notice and close the connection
sessionRegistry.sendMessageAndClose(principal, Message.echo("Session closed"));
```

---

## 5. Advanced Usage / Extension Points

### 5.1 Handshake authentication

Implement `HandshakeAuth#validPrincipal` to validate user identity during the WebSocket handshake:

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

### 5.2 Custom message handler

Implement `HandlerMessageService#handlerMessage` to customize inbound message processing (auto-configuration backs off via `@ConditionalOnMissingBean`), or register `CmdStrategy` beans named after each `cmd` to plug into the default `CmdDispatcher`:

```java
@Component
public class CustomHandlerMessageService implements HandlerMessageService {
    @Override
    public void handlerMessage(AuthPrincipal authPrincipal, WebSocketSessionWrapper session,
            TextMessage textMessage) {
        // Custom inbound message handling
        chatService.process(authPrincipal, textMessage.getPayload());
    }
}
```

### 5.3 Connection lifecycle listener

Implement `WebSocketHandlerListener` to listen for open, binary, pong, error, and close events:

```java
@Component
public class ConnectionListener implements WebSocketHandlerListener {
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        log.info("User online: {}", session.getPrincipal());
    }

    @Override
    public void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
    }

    @Override
    public void handlePongMessage(WebSocketSession session, PongMessage message) {
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("Transport error: {}", session.getPrincipal(), exception);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        log.info("User offline: {}, status={}", session.getPrincipal(), status);
    }
}
```

---

## 6. Interplay with Other Modules

| Module                        | How They Cooperate                                                                    |
|-------------------------------|---------------------------------------------------------------------------------------|
| `ddf-common-redis`            | Cluster online state hash and Redis Pub/Sub topics (`redirect_cmd`, `return_message`) |
| `ddf-common-distributed-lock` | Optional distributed locking for cross-node session online/offline transitions        |
| `ddf-common-core`             | JSON serialization, thread pools, and other fundamentals                              |

---

## 7. FAQ

**Q1: How are messages routed and broadcast across nodes in a cluster?**
`WsMessageService#executeCmd` with `SendMode.ALL` pushes to all local sessions and publishes to Redis Pub/Sub topic `redirect_cmd` so other nodes broadcast to their local sessions via `RedirectCmdListener`. `SendMode.SINGLE` looks up the owning node via `WsSessionRegistry#findRemoteSession`, forwards via `redirect_cmd`, and returns synchronous responses via `return_message`.

**Q2: How should WebSocket CORS origins be secured in production?**
`WebSocketConfig` currently registers `.setAllowedOrigins("*")` on the default handler registration. In production, enforce origin checks at the API gateway or register a custom `WebSocketConfigurer` restricting concrete allowed origins.

**Q3: Is message encryption mandatory?**
No. `message-secret` (boolean) and `handshake-token-secret` (boolean) are disabled by default. Enable them together with `rsa-private-key` (or a custom `EncryptProcessor` referenced by `secret-bean-name`) when encrypted transport is required.

**Q4: How to keep long-lived connections?**
Clients should send `"PING"` periodically (the server replies `"PONG"`). The server controls idle timeout recycling via `customize.websocket.properties.max-session-idle-timeout`.

---

## 8. References

- Source: `WebSocketConfig`, `WsMessageServiceImpl`, `WsSessionRegistry`, `CmdDispatcher`, `PendingRequestTracker`
- Spring WebSocket docs: https://docs.spring.io/spring-framework/reference/web/websocket.html
