# CLAUDE.md

## 模块简介

基于 FastDFS（`com.github.tobato:fastdfs-client`）与 FFmpeg 的文件、图片缩略图及视频封面处理模块。

## 核心类

| 类路径                                              | 功能                              |
|--------------------------------------------------|---------------------------------|
| `com.ddf.common.vps.config.VpsAutoConfiguration` | VPS 自动配置（注册 `VpsClient`）        |
| `com.ddf.common.vps.config.VpsProperties`        | 配置属性（前缀 `customizer.infra.vps`） |
| `com.ddf.common.vps.helper.VpsClient`            | FastDFS 文件/图片缩略图/视频封面上传客户端      |
| `com.ddf.common.vps.util.VpsUtil`                | 本地 FFmpeg 截帧与 FastDFS 物理路径解析工具  |
| `com.ddf.common.vps.dto.UploadResponse`          | 上传返回结果模型                        |

## 使用说明

### 配置

FastDFS 连接复用 `fastdfs-client` 的 `fdfs.*`，本模块专属配置前缀为 `customizer.infra.vps`：

```yaml
fdfs:
  tracker-list:
    - 127.0.0.1:22122
  web-server-url: http://127.0.0.1:8888
  thumb-image:
    width: 150
    height: 150

customizer:
  infra:
    vps:
      ffmpeg-tmp-path: /opt/ffmpeg/tmp/
      fdfs-base-path: /data/fastdfs
```

### 上传文件

```java
@Autowired
private VpsClient vpsClient;

public UploadResponse uploadFile(MultipartFile file) {
    return vpsClient.uploadFile(file);
}

public UploadResponse uploadVideoWithCover(MultipartFile video) {
    return vpsClient.uploadFile(video, true);
}
```

## 注意事项

1. **依赖边界**：`spring-boot-starter-web` 在 `pom.xml` 中为 `<optional>true</optional>`，非 Web 应用不会被动引入 Servlet 容器。
2. **路径遍历防护**：`VpsClient#uploadFile(String filePath, ThumbImage)` 强制校验 `filePath` 必须位于 `customizer.infra.vps.ffmpeg-tmp-path` 目录下。
3. **SSRF 与命令注入防护**：`VpsUtil#cutVideoCover` 通过 `ProcessBuilder` 参数数组调用 `ffmpeg` 并拒绝 `http://` / `https://` / `ftp://` / `file://` 路径，仅允许本地视频文件。
