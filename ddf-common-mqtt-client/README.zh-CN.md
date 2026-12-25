# ddf-common-mqtt-client

> 基于 `ddf-common-mqtt` 的上层业务模型封装模块。提供面向私聊/群聊/通知场景的强类型 Topic 模型（`MqttTopicDefine` 及其实现类）、结构化消息体抽象（`MessageBody` / `TextMessageBody`）以及示例发布控制器 `MqttClientController`（`POST /mqtt/client/publish`）。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-mqtt-client` 解决的是 **「在业务层规范 Topic 命名与结构化消息体，避免散落硬编码字符串 Topic」** 问题。

| 场景          | 典型问题                   | 模块提供的能力                                                                                                              |
|-------------|------------------------|----------------------------------------------------------------------------------------------------------------------|
| 业务 Topic 规范 | 私聊/群聊/通知 Topic 容易拼错或冲突 | 提供 `MqttTopicDefine` 抽象及 `Im2PointMqttTopic`、`ImChatRoomMqttTopic`、`Notice2PointMqttTopic`、`NoticeChatRoomMqttTopic` |
| 消息体结构化      | 业务层手动拼接 JSON 易出错       | `MqttMessageRequest<T extends MessageBody>` 与 `AbstractMessageBody` / `TextMessageBody`                              |
| 统一发布入口      | 外部系统或演示环境经 HTTP 触发发布   | `MqttClientAutoConfiguration` 自动导入 `MqttClientController`（`POST /mqtt/client/publish`）                               |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-mqtt-client</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

> 本模块已传递依赖 `ddf-common-mqtt`，无需重复引入。

---

## 3. 最小化配置

连接配置完全复用 `ddf-common-mqtt` 的 **`customizer.infra.mqtt`**（`EmqConnectionProperties`）：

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

## 4. 核心 API 使用指南

### 4.1 使用内置 Topic 与消息体模型

模块内置 4 种常用 Topic 实现（均实现 `MqttTopicDefine`）：

- `Im2PointMqttTopic`：点对点私聊 Topic
- `ImChatRoomMqttTopic`：聊天室群聊 Topic
- `Notice2PointMqttTopic`：点对点通知 Topic
- `NoticeChatRoomMqttTopic`：聊天室通知 Topic

```java
@Autowired
private MqttClientController mqttClientController;

public ResponseData<MqttMessageResponse> sendPrivateText(String targetUserId, String text) {
    TextMessageBody body = new TextMessageBody();
    body.setMsgTitle("新消息提醒");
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

> `MqttClientController#publish` 会将 `request.getTopic().getFullTopic()` 与 `JsonUtil.toJson(request.getBody())` 转换为 `InnerMqttMessageRequest` 后委派给 `MqttPublishClient#publish`。

### 4.2 扩展自定义 Topic 与消息体

- 继承 `AbstractPoint2PointTopic` 或 `AbstractGroupMqttTopic`（或实现 `MqttTopicDefine`）定义业务专属前缀及 `convertTopicObj(fullTopic)` 反解析规则。
- 继承 `AbstractMessageBody`（或实现 `MessageBody`）扩展图片、卡片、指令等业务消息体字段。

---

## 5. 与其他模块协作

| 模块                | 协作方式                                                 |
|-------------------|------------------------------------------------------|
| `ddf-common-mqtt` | 提供底层 `EmqConnectionProperties` 与 `MqttPublishClient` |
| `ddf-common-core` | 提供 `BeanCopierUtils`、`JsonUtil` 等工具支撑                |

---

## 6. FAQ

**Q1：本模块与 `ddf-common-mqtt` 有什么区别？**  
`ddf-common-mqtt` 提供连接管理、QoS 线程池、重试与发布客户端 `MqttPublishClient`；`ddf-common-mqtt-client` 在其上补充了强类型 Topic、消息体模型与 `MqttClientController` 示例入口。

**Q2：生产环境使用 `MqttClientController` 需要注意什么？**  
`MqttClientController` 暴露的 `POST /mqtt/client/publish` 为示例开放接口，生产环境务必置于鉴权保护或仅限内网调用，或直接注入底层 `MqttPublishClient` 在业务服务内部调用。

---

## 7. 参考

- 源码：`config/MqttClientAutoConfiguration.java`、`controller/MqttClientController.java`、`model/request/MqttMessageRequest.java`
- 源码：`model/support/topic/MqttTopicDefine.java`、`model/support/body/MessageBody.java`、`model/support/body/TextMessageBody.java`
- 底层模块：[ddf-common-mqtt](../ddf-common-mqtt/README.zh-CN.md)
