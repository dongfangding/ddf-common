# ddf-common-mqtt

> Server-side MQTT v5 and EMQX integration module built on Eclipse Paho MQTT v5. Provides
> `MqttAsyncClient` auto-configuration, QoS-isolated thread pools and exponential-backoff retries via
> `MqttPublishClient`, payload-size & rate-limit guards, and EMQX proxy / HTTP Auth / ACL endpoints (`EmqController`).

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-mqtt` solves **"server-side super-client publishing to EMQX / MQTT brokers and EMQX HTTP authentication/ACL integration"**.

| Scenario                       | Typical Problem                                         | What This Module Provides                                                                            |
|--------------------------------|---------------------------------------------------------|------------------------------------------------------------------------------------------------------|
| Server-side message publishing | Different QoS tiers contend for the same sender threads | `MqttPublishClient` with dedicated `qos0Executors`, `qos1Executors`, and `qos2Executors` pools       |
| Payload & traffic protection   | Oversized payloads cause EMQX to drop connections       | `MqttPublishCheckerListener` enforces `max-payload-size` (default 256 KB) and `publish-rate-limit`   |
| Transient network resilience   | Occasional publish failures need graceful retry         | Built-in `RetryTemplate` (100 ms → 5 s exponential backoff, max 3 attempts) + Paho auto-reconnect    |
| Multi-protocol broker URLs     | Backend uses TCP while frontends use WS / WSS           | `connection-urls` indexed by `MQTTProtocolEnum`, exposed via `/mqtt/proxy/getConnectionInfo`         |
| EMQX HTTP Auth & ACL           | Distinguish server super-clients from end-user tokens   | `EmqController` (`/mqtt/proxy/authenticate`, `/acl/superuser`, `/acl`) + `EmqClientAuthenticate` SPI |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-mqtt</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

---

## 3. Minimum Configuration

Properties bind to `com.ddf.common.boot.mqtt.config.properties.EmqConnectionProperties` under **`customizer.infra.mqtt`**:

```yaml
customizer:
  infra:
    mqtt:
      enable: true                            # Enable MQTT auto-configuration (default false)
      connection-urls:                        # Protocol-to-URL list (mqtt_tcp is required for server startup)
        - protocol: mqtt_tcp                  # Matches MQTTProtocolEnum.MQTT_TCP
          url: tcp://localhost:1883           # Use ssl://host:8883 for TLS
        - protocol: mqtt_ws                   # Optional: returned by /mqtt/proxy/getConnectionInfo
          url: ws://localhost:8083/mqtt
        - protocol: mqtt_wss                  # Optional
          url: wss://mqtt.example.com:8084/mqtt
      client:                                 # Server super-client credentials (required)
        client-id-prefix: DefaultClientId     # Effective clientId = <prefix>-<localHostAddress>-<server.port>
        username: admin
        password: password
      max-payload-size: 262144                # Max payload size in bytes, default 256 KB (keep below EMQX limit)
      publish-rate-limit: 5000                # Per-instance publish rate limit, default 5000
      qos0-executors: qos0Executors           # Bean name for QoS 0 executor (auto-registered by default)
      qos1-executors: qos1Executors           # Bean name for QoS 1 executor
      qos2-executors: qos2Executors           # Bean name for QoS 2 executor
```

### Supported Protocols (`MQTTProtocolEnum`)

| Enum Constant | `protocol` Value | Notes                                      |
|---------------|------------------|--------------------------------------------|
| `MQTT_TCP`    | `mqtt_tcp`       | Required by server-side `MqttAsyncClient`  |
| `MQTT_HTTP`   | `mqtt_http`      | HTTP endpoint                              |
| `MQTT_WS`     | `mqtt_ws`        | WebSocket endpoint for browser/app clients |
| `MQTT_WSS`    | `mqtt_wss`       | WebSocket over TLS endpoint                |

> Connection options note: `MqttAutoConfiguration` builds `MqttAsyncClient` with `MemoryPersistence`, `keepAliveInterval=60s`, `connectionTimeout=30s`, `maxReconnectDelay=10000ms`, `cleanStart=true`, `receiveMaximum=10000`, and `automaticReconnect=true`.

---

## 4. Core API Guide

### 4.1 Sync / Async Publishing (`MqttPublishClient`)

```java
@Autowired
private MqttPublishClient mqttPublishClient;

public ResponseData<MqttMessageResponse> sendOrderNotice(String userId, Object payload) {
    MqttMessageControl control = new MqttMessageControl();
    control.setQos(MqttQosEnum.AT_LAST_ONCE);  // QoS 1 (default)
    control.setAsync(false);                   // false = sync, true = dispatch to QoS thread pool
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

### 4.2 QoS Levels (`MqttQosEnum`)

| Level | Enum Constant  | Semantics                           | Default Executor Bean |
|-------|----------------|-------------------------------------|-----------------------|
| 0     | `AT_MOST_ONCE` | At most once, no delivery guarantee | `qos0Executors`       |
| 1     | `AT_LAST_ONCE` | At least once, possible duplicates  | `qos1Executors`       |
| 2     | `EXACTLY_ONCE` | Exactly once, no duplicates         | `qos2Executors`       |

### 4.3 Built-in EMQX Proxy Endpoints (`EmqController`, `/mqtt/proxy`)

| Endpoint                            | Purpose                                                                                          |
|-------------------------------------|--------------------------------------------------------------------------------------------------|
| `POST /mqtt/proxy/publish`          | Accepts `InnerMqttMessageRequest` and delegates to `MqttPublishClient`                           |
| `GET /mqtt/proxy/getConnectionInfo` | Resolves URL for the requested `protocol` from `connection-urls`                                 |
| `POST /mqtt/proxy/authenticate`     | EMQX HTTP auth webhook: matches server `client` first, else delegates to `EmqClientAuthenticate` |
| `POST /mqtt/proxy/acl/superuser`    | EMQX superuser webhook: checks `client-id-prefix` and `client.username`                          |
| `POST /mqtt/proxy/acl`              | Regular-client ACL webhook: blocks wildcards and direct client publishing (`action=2`)           |

---

## 5. Advanced Usage / Extension Points

### 5.1 Custom Client Authentication (`EmqClientAuthenticate`)

Register an `EmqClientAuthenticate` bean to validate non-server MQTT clients in `EmqController#authenticate`:

```java
@Component
public class BizEmqClientAuthenticate implements EmqClientAuthenticate {

    @Override
    public EmqClientAuthenticateResponse authenticate(EmqAuthenticateRequest request) {
        boolean valid = authService.verifyMqttToken(request.getUsername(), request.getPassword());
        return valid
            ? EmqClientAuthenticateResponse.success()
            : EmqClientAuthenticateResponse.failure("invalid mqtt credentials");
    }
}
```

### 5.2 Publish Lifecycle Listeners (`MqttPublishListener`)

Implement `MqttPublishListener` as a Spring bean to run pre-publish checks (`beforePublish`) or async post-publish archiving (`afterPublish`). `MqttPublishCheckerListener` is registered by default to enforce `max-payload-size`.

### 5.3 Custom QoS Thread Pools

The default `qos0Executors`, `qos1Executors`, and `qos2Executors` beans use `@ConditionalOnMissingBean`; declare a `ThreadPoolTaskExecutor` bean with the same name to override:

```java
@Bean(name = "qos1Executors")
public ThreadPoolTaskExecutor qos1Executors() {
    return ThreadBuilderHelper.buildThreadExecutor("custom-mqtt-qos1-", 16, 2000);
}
```

---

## 6. Interplay with Other Modules

| Module                   | How They Cooperate                                                                                         |
|--------------------------|------------------------------------------------------------------------------------------------------------|
| `ddf-common-mqtt-client` | Higher-level business wrapper providing typed `MqttTopicDefine` / `MessageBody` and `MqttClientController` |
| `ddf-common-core`        | Supplies `EnvironmentHelper`, `ThreadBuilderHelper`, and `PreconditionUtil`                                |
| `ddf-common-api`         | Supplies `ResponseData`, `BusinessException`, and `NetUtils`                                               |

---

## 7. FAQ

**Q1: Why does startup fail with a missing TCP protocol error when `enable: true`?**  
`MqttAutoConfiguration#mqttClient` looks up `protocol: mqtt_tcp` (`MQTTProtocolEnum.MQTT_TCP`) in `connection-urls` and requires a non-null `client` block. Make sure both are configured.

**Q2: How do I enable TLS/SSL?**  
Set the `mqtt_tcp` entry's `url` to `ssl://host:8883` (and `mqtt_wss` to `wss://...` for browser clients). There is no standalone `ssl-enabled` property.

**Q3: How is the server `clientId` constructed?**  
`EmqConnectionProperties#getClientId()` builds `<client.client-id-prefix>-<localHostAddress>-<server.port>`, preventing clientId collisions across instances.

**Q4: Does this module provide subscription consumers?**  
The module focuses on server-side publishing and EMQX auth/ACL webhooks (`MqttCallback#messageArrived` is intentionally a no-op). Register custom subscriptions directly on the injected `MqttAsyncClient` if needed.

---

## 8. References

- Source: `config/MqttAutoConfiguration.java`, `config/properties/EmqConnectionProperties.java`
- Source: `client/MqttPublishClient.java`, `client/DefaultMqttPublishImpl.java`, `controller/EmqController.java`
- Source: `extra/EmqClientAuthenticate.java`, `extra/MqttPublishListener.java`, `enume/MQTTProtocolEnum.java`
- Eclipse Paho MQTT v5 docs: https://www.eclipse.org/paho/
