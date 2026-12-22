# ddf-common-netty-broker

> Custom TCP protocol communication module built on Netty. Provides `BrokerServer`, `TCPClient`,
> `RequestContent<T>` message framing, `RequestContentCodec`, and SSL/TLS (JKS) transport for
> custom long-lived TCP gateways and proprietary protocols.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-netty-broker` solves **"building custom-protocol Netty NIO TCP long-lived connections"**.

| Scenario                   | Typical Problem                                        | What This Module Provides                                                     |
|----------------------------|--------------------------------------------------------|-------------------------------------------------------------------------------|
| Proprietary TCP protocols  | HTTP is unsuitable for full-duplex binary/custom links | `BrokerServer`, `TCPClient`, and `RequestContent<T>`                          |
| Custom framing & metadata  | Packet fragmentation and header propagation            | `RequestContentCodec` with `extra` key-value metadata headers                 |
| Encrypted transport        | Public-network eavesdropping                           | `KeyManagerFactoryHelper` loading server JKS keystores                        |
| Graceful resource shutdown | Leaked Netty EventLoopGroups or schedulers on stop     | `BrokerServer#close()` cleanly stops `syncExecutor` and `EventLoopGroup`s     |

> **Note**: Excluded from Maven Central deployment (`excludeArtifacts` in root `pom.xml`). Build locally if needed.

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-netty-broker</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. Minimum Configuration

Properties bind to `com.ddf.boot.netty.broker.server.properties.BrokerProperties` (via `NettyBrokerAutoConfiguration`) under prefix **`netty-broker`**:

```yaml
netty-broker:
  port: 8888                          # Server listen port, default 8888
  ssl: false                          # Enable SSL/TLS, default false
  server-jks-path: ""                 # Required when ssl=true: JKS keystore path
  server-jks-password: ""             # Required when ssl=true: JKS keystore password
  so-snd-buf: 1048576                 # ChannelOption.SO_SNDBUF, default 1 MB (1048576)
  so-rec-buf: 1048576                 # ChannelOption.SO_RCVBUF, default 1 MB (1048576)
  allow-idle-seconds: 60              # Allowed client idle heartbeat timeout in seconds, default 60
```

> When `ssl: true`, you must supply real `server-jks-path` and `server-jks-password` values (built-in test certificates are disallowed).

---

## 4. Core API Guide

### 4.1 Starting and Stopping `BrokerServer`

`NettyBrokerAutoConfiguration` binds `BrokerProperties` only; manage `BrokerServer` lifecycle in your application (note that `start()` blocks on `closeFuture().sync()`, so run it on a dedicated thread):

```java
@Component
@RequiredArgsConstructor
public class BrokerLifecycle {

    private final BrokerProperties brokerProperties;
    private BrokerServer brokerServer;

    @PostConstruct
    public void startAsync() {
        brokerServer = new BrokerServer(brokerProperties);
        Thread serverThread = new Thread(brokerServer::start, "netty-broker-main");
        serverThread.setDaemon(false);
        serverThread.start();
    }

    @PreDestroy
    public void stop() {
        if (brokerServer != null) {
            brokerServer.close();
        }
    }
}
```

### 4.2 Constructing Messages (`RequestContent<T>`)

```java
RequestContent<Map<String, String>> request = RequestContent.request("BIZ_CMD", data);
request.setClientChannel("default");
request.setExtra("traceId: " + UUID.randomUUID());
```

---

## 5. Security & Production Notes

- **No built-in authentication**: `BrokerServer` does **not** include client authentication or authorization. Deploy on a trusted internal network or add handshake authentication / IP allowlisting in `ServerInboundHandler`.
- **SSL certificates**: When `netty-broker.ssl=true`, provision dedicated JKS certificates via your secret manager.

---

## 6. Interplay with Other Modules

| Module                 | How They Cooperate                                                                     |
|------------------------|----------------------------------------------------------------------------------------|
| `ddf-common-api`       | Supplies `JsonUtil`                                                                    |
| `ddf-common-core`      | Supplies `IdsUtil` for `requestId` generation                                          |
| `ddf-common-websocket` | Prefer `ddf-common-websocket` / `stomp` for browsers; use this module for native TCP   |

---

## 7. References

- Source: `config/NettyBrokerAutoConfiguration.java`, `server/properties/BrokerProperties.java`, `server/BrokerServer.java`
- Source: `client/TCPClient.java`, `codec/RequestContentCodec.java`, `message/RequestContent.java`, `ssl/KeyManagerFactoryHelper.java`
- Netty docs: https://netty.io/wiki/
