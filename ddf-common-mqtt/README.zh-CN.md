# ddf-common-mqtt

> 基于 Eclipse Paho MQTT v5 与 EMQX 的服务端 MQTT 集成模块。提供 `MqttAsyncClient` 自动装配、按 QoS 分离线程池与指数退避重试的 `MqttPublishClient` 发布客户端、负载大小与单机限流校验、以及 EMQX 代理连接下发 / HTTP 认证 / ACL 示例接口（`EmqController`）。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-mqtt` 解决的是 **「服务端作为超级客户端接入 EMQX / MQTT Broker 进行消息发布，并配合 EMQX HTTP Auth/ACL 完成客户端鉴权」** 问题。

| 场景        | 典型问题                      | 模块提供的能力                                                                                             |
|-----------|---------------------------|-----------------------------------------------------------------------------------------------------|
| 服务端消息下发   | 多业务线需按 QoS 隔离发送、避免互相阻塞    | `MqttPublishClient` 内置 `qos0Executors` / `qos1Executors` / `qos2Executors` 独立线程池                    |
| 负载与流量保护   | 超大 payload 导致 EMQX 强制踢断连接 | `MqttPublishCheckerListener` 校验 `max-payload-size`（默认 256KB）与 `publish-rate-limit`                  |
| 弱网/瞬断容错   | 发送偶发失败需要平滑重试              | 内置 `RetryTemplate`（指数退避 100ms → 5s，最多 3 次）与 Paho 自动重连                                               |
| 多协议地址下发   | 服务端走 TCP，前端走 WS/WSS       | `connection-urls` 按 `MQTTProtocolEnum` 配置多协议地址，由 `/mqtt/proxy/getConnectionInfo` 下发                 |
| EMQX 认证鉴权 | 需统一校验服务端超级账号与普通客户端 Token  | `EmqController` 提供 `/mqtt/proxy/authenticate`、`/acl/superuser`、`/acl` 及 `EmqClientAuthenticate` 扩展点 |

---

## 2. 依赖引入

```xml

<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-mqtt</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. 最小化配置

配置类为 `com.ddf.common.boot.mqtt.config.properties.EmqConnectionProperties`，配置前缀为 **`customizer.infra.mqtt`**：

```yaml
customizer:
    infra:
        mqtt:
            enable: true                            # 是否启用 MQTT 自动装配（默认 false）
            connection-urls: # 多协议连接地址列表（服务端启动必须配置 mqtt_tcp）
                -   protocol: mqtt_tcp                  # 对应 MQTTProtocolEnum.MQTT_TCP
                    url: tcp://localhost:1883           # 启用 TLS 时使用 ssl://host:8883
                -   protocol: mqtt_ws                   # 可选：供前端通过 getConnectionInfo 获取
                    url: ws://localhost:8083/mqtt
                -   protocol: mqtt_wss                  # 可选
                    url: wss://mqtt.example.com:8084/mqtt
            client: # 服务端连接 Broker 使用的客户端凭证（必需）
                client-id-prefix: DefaultClientId     # 实际 clientId = <prefix>-<localHostAddress>-<server.port>
                username: admin
                password: password
            max-payload-size: 262144                # 单条消息最大 payload 字节数，默认 256KB（需小于 EMQX 自身上限）
            publish-rate-limit: 5000                # 单机发布限流阈值，默认 5000
            qos0-executors: qos0Executors           # QoS 0 发送线程池 Bean 名称（默认已自动注册）
            qos1-executors: qos1Executors           # QoS 1 发送线程池 Bean 名称
            qos2-executors: qos2Executors           # QoS 2 发送线程池 Bean 名称
```

### 协议枚举值（`MQTTProtocolEnum`）

| 枚举常量        | `protocol` 配置值 | 说明                       |
|-------------|----------------|--------------------------|
| `MQTT_TCP`  | `mqtt_tcp`     | 服务端 `MqttAsyncClient` 必需 |
| `MQTT_HTTP` | `mqtt_http`    | HTTP 协议地址                |
| `MQTT_WS`   | `mqtt_ws`      | WebSocket 地址             |
| `MQTT_WSS`  | `mqtt_wss`     | WebSocket over TLS 地址    |

> 连接参数说明：`MqttAutoConfiguration` 默认以 `MemoryPersistence` 构造 `MqttAsyncClient`，内置连接选项为 `keepAliveInterval=60s`、`connectionTimeout=30s`、`maxReconnectDelay=10000ms`、`cleanStart=true`、`receiveMaximum=10000`、`automaticReconnect=true`。

---

## 4. 核心 API 使用指南

### 4.1 同步 / 异步发布消息（`MqttPublishClient`）

```java

@Autowired
private MqttPublishClient mqttPublishClient;

public ResponseData<MqttMessageResponse> sendOrderNotice(String userId, Object payload) {
    MqttMessageControl control = new MqttMessageControl();
    control.setQos(MqttQosEnum.AT_LAST_ONCE);  // QoS 1（默认）
    control.setAsync(false);                   // false 同步等待回执，true 投递到对应 QoS 线程池异步发送
    control.setRetain(false);

    InnerMqttMessageRequest request = new InnerMqttMessageRequest();
    request.setTopic("p2p/notice/" + userId);
    request.setBizType("order");
    request.setMessageCode("ORDER_PAID");
    request.setBody(JsonUtil.toJson(payload));
    request.setControl(control);

    return mqttPublishClient.publish(request);
}
```

### 4.2 QoS 等级说明（`MqttQosEnum`）

| 等级 | 枚举值            | 说明         | 对应默认线程池 Bean    |
|----|----------------|------------|-----------------|
| 0  | `AT_MOST_ONCE` | 最多一次，不保证送达 | `qos0Executors` |
| 1  | `AT_LAST_ONCE` | 最少一次，可能重复  | `qos1Executors` |
| 2  | `EXACTLY_ONCE` | 恰好一次，保证不重复 | `qos2Executors` |

### 4.3 内置 EMQX 代理端点（`EmqController`，`/mqtt/proxy`）

| 端点                                  | 说明                                                             |
|-------------------------------------|----------------------------------------------------------------|
| `POST /mqtt/proxy/publish`          | 接收 `InnerMqttMessageRequest` 调用 `MqttPublishClient` 发布消息       |
| `GET /mqtt/proxy/getConnectionInfo` | 按 `protocol` 查询 `connection-urls` 中对应的连接地址                     |
| `POST /mqtt/proxy/authenticate`     | EMQX HTTP 认证回调：先匹配服务端 `client` 配置，否则委派 `EmqClientAuthenticate` |
| `POST /mqtt/proxy/acl/superuser`    | EMQX 超级用户回调：校验 `client-id-prefix` 与 `client.username`          |
| `POST /mqtt/proxy/acl`              | 普通客户端 ACL 回调：禁止通配符订阅与客户端直接发布（`action=2`）                       |

---

## 5. 进阶用法 / 扩展点

### 5.1 实现客户端连接认证（`EmqClientAuthenticate`）

当 EMQX HTTP 认证请求不是服务端超级客户端时，`EmqController#authenticate` 会委派给业务方注册的 `EmqClientAuthenticate` Bean：

```java

@Component
public class BizEmqClientAuthenticate implements EmqClientAuthenticate {

    @Override
    public EmqClientAuthenticateResponse authenticate(EmqAuthenticateRequest request) {
        boolean valid = authService.verifyMqttToken(request.getUsername(), request.getPassword());
        return valid ? EmqClientAuthenticateResponse.success() : EmqClientAuthenticateResponse.failure("invalid mqtt credentials");
    }
}
```

### 5.2 注册消息发布监听器（`MqttPublishListener`）

实现 `MqttPublishListener` 并注册为 Spring Bean，可在发送前（`beforePublish`）做拦截/校验，或在发送后（`afterPublish`）异步落库消息记录（模块已内置 `MqttPublishCheckerListener` 做 payload 大小校验）：

```java

@Component
public class MessageArchiveListener implements MqttPublishListener {

    @Override
    public void beforePublish(MqttMessage message, MqttMessagePayload payload, InnerMqttMessageRequest request) {
        // 发送前校验或打标
    }

    @Override
    public void afterPublish(MqttMessage message, MqttMessagePayload payload) {
        // 建议异步执行，避免阻塞发送线程
    }
}
```

### 5.3 自定义 QoS 线程池

默认线程池 `qos0Executors` / `qos1Executors` / `qos2Executors` 均带有 `@ConditionalOnMissingBean`，在业务配置中注册同名 `ThreadPoolTaskExecutor` Bean 即可覆盖：

```java

@Bean(name = "qos1Executors")
public ThreadPoolTaskExecutor qos1Executors() {
    return ThreadBuilderHelper.buildThreadExecutor("custom-mqtt-qos1-", 16, 2000);
}
```

---

## 6. 与其他模块协作

| 模块                       | 协作方式                                                                    |
|--------------------------|-------------------------------------------------------------------------|
| `ddf-common-mqtt-client` | 上层业务封装，提供强类型 `MqttTopicDefine` / `MessageBody` 与 `MqttClientController` |
| `ddf-common-core`        | 提供 `EnvironmentHelper`、`ThreadBuilderHelper`、`PreconditionUtil`         |
| `ddf-common-api`         | 提供 `ResponseData`、`BusinessException`、`NetUtils`                        |

---

## 7. FAQ

**Q1：为什么开启 `enable: true` 后启动报错提示缺少 TCP 协议配置？**  
`MqttAutoConfiguration#mqttClient` 会固定按 `protocol: mqtt_tcp`（`MQTTProtocolEnum.MQTT_TCP`）从 `connection-urls` 中读取服务端连接地址，并强制要求 `client` 节点非空。请确认配置中已包含 `protocol: mqtt_tcp` 项与 `client` 节点。

**Q2：如何启用 TLS/SSL 加密连接？**  
直接将 `connection-urls` 中 `mqtt_tcp` 对应的 `url` 改为 Paho 支持的 `ssl://host:8883`（前端对应配 `mqtt_wss` 为 `wss://...`），模块本身没有单独的 `ssl-enabled` 布尔属性。

**Q3：服务端 `clientId` 是怎么生成的？**  
由 `EmqConnectionProperties#getClientId()` 自动拼接为 `<client.client-id-prefix>-<localHostAddress>-<server.port>`，多实例部署时天然避免 clientId 冲突导致互踢。

**Q4：本模块是否包含消息订阅消费能力？**  
当前模块聚焦于服务端发布链路与 EMQX 认证/ACL 接入，`MqttCallback#messageArrived` 默认留空；如需订阅消费请基于注入的 `MqttAsyncClient` 自行注册回调或扩展。

---

## 8. 参考

- 源码：`config/MqttAutoConfiguration.java`、`config/properties/EmqConnectionProperties.java`
- 源码：`client/MqttPublishClient.java`、`client/DefaultMqttPublishImpl.java`、`controller/EmqController.java`
- 源码：`extra/EmqClientAuthenticate.java`、`extra/MqttPublishListener.java`、`enume/MQTTProtocolEnum.java`
- Eclipse Paho MQTT v5 文档：https://www.eclipse.org/paho/
