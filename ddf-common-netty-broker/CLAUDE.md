# CLAUDE.md

## 模块简介

基于 Netty 的自定义 TCP 协议通信模块，提供 `BrokerServer` 服务端、`TCPClient` 客户端、`RequestContent<T>` 报文协议与 SSL/TLS（JKS）支持。

## 核心类

| 类路径                                                             | 功能                             |
|-----------------------------------------------------------------|--------------------------------|
| `com.ddf.boot.netty.broker.config.NettyBrokerAutoConfiguration` | 自动绑定 `BrokerProperties`        |
| `com.ddf.boot.netty.broker.server.properties.BrokerProperties`  | 服务端配置属性（前缀 `netty-broker`）     |
| `com.ddf.boot.netty.broker.server.BrokerServer`                 | Netty TCP 服务端（含优雅停机 `close()`） |
| `com.ddf.boot.netty.broker.client.TCPClient`                    | Netty TCP 客户端                  |
| `com.ddf.boot.netty.broker.codec.RequestContentCodec`           | 自定义协议编解码器                      |
| `com.ddf.boot.netty.broker.message.RequestContent`              | 通道传输报文模型                       |
| `com.ddf.boot.netty.broker.ssl.KeyManagerFactoryHelper`         | SSL JKS 证书加载辅助类                |

## 配置（`BrokerProperties`，前缀 `netty-broker`）

```yaml
netty-broker:
  port: 8888
  ssl: false
  server-jks-path: ""
  server-jks-password: ""
  so-snd-buf: 1048576
  so-rec-buf: 1048576
  allow-idle-seconds: 60
```

## 注意事项

1. **配置前缀**：实际前缀为 `netty-broker`（非 `ddf.netty-broker`），`ssl` 为顶层布尔值（非 `ssl.enabled`）。
2. **启动阻塞**：`BrokerServer#start()` 内部调用 `future.channel().closeFuture().sync()`，在 Spring 容器中需在独立线程启动并在 `@PreDestroy` 调用 `close()`。
3. **无内置鉴权**：生产环境须部署在可信内网或在 `ServerInboundHandler` 中自行增加认证/白名单；开启 `ssl=true` 时必须提供真实 JKS 路径与密码。
