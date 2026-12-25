# CLAUDE.md

## 模块简介

基于 `ddf-common-mqtt` 的上层业务模型封装模块，提供面向私聊/群聊/通知场景的强类型 `MqttTopicDefine`、消息体抽象 `MessageBody` 与示例控制器 `MqttClientController`。

## 核心类

| 类路径                                                                  | 功能                                                                                                         |
|----------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------|
| `com.ddf.common.boot.mqttclient.config.MqttClientAutoConfiguration`  | 自动导入 `MqttClientController`                                                                                |
| `com.ddf.common.boot.mqttclient.controller.MqttClientController`     | `POST /mqtt/client/publish` 示例发布端点                                                                         |
| `com.ddf.common.boot.mqttclient.model.request.MqttMessageRequest`    | 强类型业务消息发布请求（持 `MqttTopicDefine` 与 `MessageBody`）                                                           |
| `com.ddf.common.boot.mqttclient.model.support.topic.MqttTopicDefine` | Topic 规范接口（内置 `Im2PointMqttTopic`、`ImChatRoomMqttTopic`、`Notice2PointMqttTopic`、`NoticeChatRoomMqttTopic`） |
| `com.ddf.common.boot.mqttclient.model.support.body.TextMessageBody`  | 默认文本消息体（继承 `AbstractMessageBody`）                                                                          |

## 使用说明

配置完全复用 `ddf-common-mqtt` 的 `customizer.infra.mqtt`（`EmqConnectionProperties`），详见 [`../ddf-common-mqtt/CLAUDE.md`](../ddf-common-mqtt/CLAUDE.md)。

```java
TextMessageBody body = new TextMessageBody();
body.setMsg("hello");

MqttMessageRequest<TextMessageBody> request = new MqttMessageRequest<>();
request.setTopic(new Im2PointMqttTopic("1001"));
request.setMessageCode("TEXT");
request.setBody(body);

mqttClientController.publish(request);
```

## 注意事项

1. **无独立配置类**：所有连接配置均通过 `ddf-common-mqtt` 的 `EmqConnectionProperties`（`customizer.infra.mqtt`）管理。
2. **接口安全**：`MqttClientController` 暴露的 `POST /mqtt/client/publish` 仅适合内网或受鉴权保护场景，生产业务建议直接注入 `MqttPublishClient` 调用。
