# CLAUDE.md

## 模块简介

基于 Eclipse Paho MQTT v5 与 EMQX 的服务端 MQTT 集成模块，提供 `MqttAsyncClient` 自动配置、按 QoS 分离线程池与重试的 `MqttPublishClient` 发布客户端，以及 EMQX HTTP 认证/ACL 示例端点（`EmqController`）。

## 核心类

| 类路径                                                                  | 功能                                                                   |
|----------------------------------------------------------------------|----------------------------------------------------------------------|
| `com.ddf.common.boot.mqtt.config.MqttAutoConfiguration`              | 自动装配 `MqttAsyncClient`、QoS 线程池、`RetryTemplate` 与 `MqttPublishClient` |
| `com.ddf.common.boot.mqtt.config.properties.EmqConnectionProperties` | 连接配置属性（前缀 `customizer.infra.mqtt`）                                   |
| `com.ddf.common.boot.mqtt.client.MqttPublishClient`                  | 对外暴露的 MQTT 发布客户端门面                                                   |
| `com.ddf.common.boot.mqtt.client.DefaultMqttPublishImpl`             | 发布核心实现（支持同步/异步、重试与监听回调）                                              |
| `com.ddf.common.boot.mqtt.controller.EmqController`                  | `/mqtt/proxy` 代理发布、连接信息查询、EMQX HTTP 认证与 ACL 端点                       |
| `com.ddf.common.boot.mqtt.extra.EmqClientAuthenticate`               | 普通客户端连接认证扩展点                                                         |
| `com.ddf.common.boot.mqtt.extra.MqttPublishListener`                 | 发布前后事件监听扩展点（内置 `MqttPublishCheckerListener`）                         |

## 使用说明

### 1. 配置（`EmqConnectionProperties`，前缀 `customizer.infra.mqtt`）

```yaml
customizer:
  infra:
    mqtt:
      enable: true
      connection-urls:
        - protocol: mqtt_tcp          # 必需，对应 MQTTProtocolEnum.MQTT_TCP
          url: tcp://localhost:1883   # TLS 使用 ssl://host:8883
        - protocol: mqtt_ws           # 可选，供客户端通过 getConnectionInfo 获取
          url: ws://localhost:8083/mqtt
      client:
        client-id-prefix: DefaultClientId
        username: admin
        password: password
      max-payload-size: 262144        # 默认 256KB
      publish-rate-limit: 5000        # 默认 5000
      qos0-executors: qos0Executors
      qos1-executors: qos1Executors
      qos2-executors: qos2Executors
```

### 2. 发布消息

```java
@Autowired
private MqttPublishClient mqttPublishClient;

MqttMessageControl control = new MqttMessageControl();
control.setAsync(false);
control.setQos(MqttQosEnum.AT_LAST_ONCE);

InnerMqttMessageRequest request = new InnerMqttMessageRequest();
request.setTopic("p2p/notice/1001");
request.setBizType("order");
request.setMessageCode("ORDER_PAID");
request.setBody(JsonUtil.toJson(data));
request.setControl(control);

ResponseData<MqttMessageResponse> response = mqttPublishClient.publish(request);
```

## 注意事项

1. **必填项**：开启 `enable: true` 时必须配置 `client` 节点以及 `connection-urls` 中的 `protocol: mqtt_tcp` 条目。
2. **ClientId 生成规则**：自动拼接为 `<client.client-id-prefix>-<localHostAddress>-<server.port>`。
3. **内置连接选项**：`MqttAutoConfiguration` 使用 `MemoryPersistence`，`keepAliveInterval=60s`、`connectionTimeout=30s`、`cleanStart=true`、`receiveMaximum=10000`、`automaticReconnect=true`。
4. **安全认证**：`EmqController#authenticate` 与 `#superuser` 要求 `client-id-prefix`、`username`、`password` 完整配置并匹配，拒绝仅凭前缀放行。
