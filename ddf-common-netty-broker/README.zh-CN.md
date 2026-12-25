# ddf-common-netty-broker

> 基于 Netty 的自定义 TCP 协议通信模块。提供 `BrokerServer` 服务端、`TCPClient` 客户端、`RequestContent<T>` 协议模型、`RequestContentCodec` 编解码器与 SSL/TLS（JKS）加密通道支持，适用于自建长连接网关或私有协议通信场景。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-netty-broker` 解决的是 **「应用基于 Netty NIO 自建自定义协议 TCP 长连接通道」** 问题。

| 场景        | 典型问题                | 模块提供的能力                                                       |
|-----------|---------------------|---------------------------------------------------------------|
| 私有协议接入    | HTTP 无法满足长连接双向通信    | `BrokerServer` + `TCPClient` + `RequestContent<T>`            |
| 自定义二进制编解码 | 需粘包/拆包与扩展头传递        | `RequestContentCodec` 编解码与 `extra` 键值对扩展头                     |
| 加密传输      | 需 TLS/SSL 加密通信      | `KeyManagerFactoryHelper` 加载服务端 JKS 证书                        |
| 资源优雅释放    | 停机时需要释放 Netty 线程与任务 | `BrokerServer#close()` 优雅关闭 `syncExecutor` 与 `EventLoopGroup` |

> **注意**：本模块默认不在 Maven Central 发布集合中（见根 `pom.xml` 的 `excludeArtifacts`），如需使用请在本地构建。

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-netty-broker</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. 最小化配置

配置类为 `com.ddf.boot.netty.broker.server.properties.BrokerProperties`（由 `NettyBrokerAutoConfiguration` 自动绑定），配置前缀为 **`netty-broker`**：

```yaml
netty-broker:
  port: 8888                          # 服务端监听端口，默认 8888
  ssl: false                          # 是否启用 SSL/TLS，默认 false
  server-jks-path: ""                 # 启用 ssl=true 时必填：服务端 JKS 证书路径
  server-jks-password: ""             # 启用 ssl=true 时必填：JKS 证书密码
  so-snd-buf: 1048576                 # ChannelOption.SO_SNDBUF，默认 1MB (1048576)
  so-rec-buf: 1048576                 # ChannelOption.SO_RCVBUF，默认 1MB (1048576)
  allow-idle-seconds: 60              # 心跳检查允许客户端空闲时间（秒），默认 60
```

> 启用 `ssl: true` 时必须配置真实的 `server-jks-path` 与 `server-jks-password`（禁止使用内置默认证书）。

---

## 4. 核心 API 使用指南

### 4.1 启动与关闭服务端（`BrokerServer`）

`NettyBrokerAutoConfiguration` 仅绑定 `BrokerProperties`，业务工程按需自行托管 `BrokerServer` 生命周期（注意 `start()` 会阻塞在 `closeFuture().sync()`，请在独立线程中启动）：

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

### 4.2 构建请求报文（`RequestContent<T>`）

```java
RequestContent<Map<String, String>> request = RequestContent.request("BIZ_CMD", data);
request.setClientChannel("default");
request.setExtra("traceId: " + UUID.randomUUID());
```

---

## 5. 安全与生产部署须知

- **无内置认证**：`BrokerServer` 当前**未内置任何客户端认证或授权机制**，任何能连通端口的客户端均可发送报文。生产环境必须部署于可信内网，或在 `ServerInboundHandler` 中自行实现首包握手鉴权与 IP 白名单。
- **SSL 证书**：启用 `netty-broker.ssl=true` 时，可通过 `keytool` 生成独立 JKS 证书并经配置中心/密钥管理系统注入路径与密码。

---

## 6. 与其他模块协作

| 模块                     | 协作方式                                                        |
|------------------------|-------------------------------------------------------------|
| `ddf-common-api`       | 提供 `JsonUtil` 等公共协议工具                                       |
| `ddf-common-core`      | 提供 `IdsUtil` 生成 `requestId`                                 |
| `ddf-common-websocket` | 浏览器端长连接推荐 `ddf-common-websocket` / `stomp`；原生 TCP 设备接入可选本模块 |

---

## 7. 参考

- 源码：`config/NettyBrokerAutoConfiguration.java`、`server/properties/BrokerProperties.java`、`server/BrokerServer.java`
- 源码：`client/TCPClient.java`、`codec/RequestContentCodec.java`、`message/RequestContent.java`、`ssl/KeyManagerFactoryHelper.java`
- Netty 文档：https://netty.io/wiki/
