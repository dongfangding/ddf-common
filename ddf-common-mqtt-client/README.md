# ddf-common-mqtt-client

> Higher-level business model wrapper built on `ddf-common-mqtt`. Provides typed Topic abstractions
> (`MqttTopicDefine` and point-to-point / chat-room implementations), structured message bodies
> (`MessageBody` / `TextMessageBody`), and an example REST endpoint (`MqttClientController` at `POST /mqtt/client/publish`).

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-mqtt-client` solves **"standardizing MQTT topic conventions and typed message payloads in business services"**.

| Scenario                 | Typical Problem                                        | What This Module Provides                                                                            |
|--------------------------|--------------------------------------------------------|------------------------------------------------------------------------------------------------------|
| Standardized MQTT topics | Hard-coded string topics drift and collide easily      | `MqttTopicDefine` plus `Im2PointMqttTopic`, `ImChatRoomMqttTopic`, `Notice2PointMqttTopic`, `NoticeChatRoomMqttTopic` |
| Typed message payloads   | Hand-building raw JSON strings is error-prone          | `MqttMessageRequest<T extends MessageBody>` and `AbstractMessageBody` / `TextMessageBody`            |
| HTTP publish facade      | Triggering MQTT publish from internal HTTP services    | `MqttClientAutoConfiguration` imports `MqttClientController` (`POST /mqtt/client/publish`)           |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-mqtt-client</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> Transitively includes `ddf-common-mqtt`.

---

## 3. Minimum Configuration

Reuses `ddf-common-mqtt`'s **`customizer.infra.mqtt`** (`EmqConnectionProperties`):

```yaml
customizer:
  infra:
    mqtt:
      enable: true
      connection-urls:
        - protocol: mqtt_tcp
          url: tcp://localhost:1883
        - protocol: mqtt_ws
          url: ws://localhost:8083/mqtt
      client:
        client-id-prefix: DefaultClientId
        username: admin
        password: password
```

---

## 4. Core API Guide

### 4.1 Built-in Topics & Message Bodies

Four built-in `MqttTopicDefine` implementations are included:

- `Im2PointMqttTopic` — point-to-point private chat topic
- `ImChatRoomMqttTopic` — chat-room group topic
- `Notice2PointMqttTopic` — point-to-point notification topic
- `NoticeChatRoomMqttTopic` — chat-room notification topic

```java
@Autowired
private MqttClientController mqttClientController;

public ResponseData<MqttMessageResponse> sendPrivateText(String targetUserId, String text) {
    TextMessageBody body = new TextMessageBody();
    body.setMsgTitle("New Message");
    body.setMsg(text);

    MqttMessageControl control = new MqttMessageControl();
    control.setQos(MqttQosEnum.AT_LAST_ONCE);
    control.setAsync(true);

    MqttMessageRequest<TextMessageBody> request = new MqttMessageRequest<>();
    request.setTopic(new Im2PointMqttTopic(targetUserId));
    request.setBizType("im_chat");
    request.setMessageCode("TEXT");
    request.setBody(body);
    request.setControl(control);

    return mqttClientController.publish(request);
}
```

> `MqttClientController#publish` converts `request.getTopic().getFullTopic()` and `JsonUtil.toJson(request.getBody())` into an `InnerMqttMessageRequest` and delegates to `MqttPublishClient#publish`.

### 4.2 Custom Topics & Payloads

- Extend `AbstractPoint2PointTopic` or `AbstractGroupMqttTopic` (or implement `MqttTopicDefine`) for custom topic prefixes and `convertTopicObj(fullTopic)` parsing.
- Extend `AbstractMessageBody` (or implement `MessageBody`) for domain-specific payload types.

---

## 5. Interplay with Other Modules

| Module            | How They Cooperate                                                               |
|-------------------|----------------------------------------------------------------------------------|
| `ddf-common-mqtt` | Provides `EmqConnectionProperties` and `MqttPublishClient`                       |
| `ddf-common-core` | Supplies `BeanCopierUtils` and `JsonUtil`                                        |

---

## 6. FAQ

**Q1: How does this module differ from `ddf-common-mqtt`?**  
`ddf-common-mqtt` handles broker connection management, QoS thread pools, retries, and `MqttPublishClient`. `ddf-common-mqtt-client` layers typed Topic/MessageBody abstractions and `MqttClientController` on top.

**Q2: Should `MqttClientController` be exposed publicly?**  
No. `POST /mqtt/client/publish` is an example endpoint — protect it with authentication/internal network rules in production, or inject `MqttPublishClient` directly inside your service layer.

---

## 7. References

- Source: `config/MqttClientAutoConfiguration.java`, `controller/MqttClientController.java`, `model/request/MqttMessageRequest.java`
- Source: `model/support/topic/MqttTopicDefine.java`, `model/support/body/MessageBody.java`, `model/support/body/TextMessageBody.java`
- Base module: [ddf-common-mqtt](../ddf-common-mqtt/README.md)
