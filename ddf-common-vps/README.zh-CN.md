# ddf-common-vps

> 基于 FastDFS 与 FFmpeg 的文件、图片及视频封面处理模块。通过 `VpsClient` 封装图片上传/缩略图生成、批量上传与视频截帧上传，并通过 `VpsUtil` 提供安全的本地 FFmpeg 截帧与 FastDFS 物理路径解析工具。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-vps` 解决的是 **「FastDFS 文件存储与图片缩略图 / 视频封面截取」** 问题。

| 场景        | 典型问题                    | 模块提供的能力                                                      |
|-----------|-------------------------|--------------------------------------------------------------|
| 图片上传与缩略图  | 上传原图后需要同步生成指定尺寸缩略图      | `VpsClient` 基于 `fastdfs-client` 自动识别图片扩展名并生成缩略图              |
| 批量文件上传    | 一次表单提交多张图片或附件           | `VpsClient#batchUploadFile(MultipartFile[])`                 |
| 视频上传与封面截帧 | 上传视频后需自动提取封面图           | `VpsClient#uploadFile(file, true)` + `VpsUtil#cutVideoCover` |
| 安全边界防护    | 本地文件上传与 FFmpeg 调用存在安全隐患 | 限制本地上传目录防路径遍历；`VpsUtil` 拒绝远程 URL 防 SSRF 且使用参数数组防命令注入         |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-vps</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

依赖边界说明：

- `com.github.tobato:fastdfs-client`（已排除 `logback-classic`）与 `ddf-common-core`
- `spring-boot-starter-web` 声明为 `<optional>true</optional>`：非 Web 场景引入时不会强拉 Servlet 容器依赖；使用 `MultipartFile` 上传接口时由业务 Web 工程提供

---

## 3. 最小化配置

模块自身配置前缀为 **`customizer.infra.vps`**（对应 `VpsProperties`），FastDFS 连接参数继续使用 `fastdfs-client` 原生 **`fdfs.*`** 前缀：

```yaml
fdfs:
  so-timeout: 1500
  connect-timeout: 600
  thumb-image:
    width: 150
    height: 150
  tracker-list:
    - 127.0.0.1:22122
  web-server-url: http://127.0.0.1:8888

customizer:
  infra:
    vps:
      ffmpeg-tmp-path: /opt/ffmpeg/tmp/    # FFmpeg 截帧临时目录，也是允许本地上传的安全目录白名单
      fdfs-base-path: /data/fastdfs        # 可选：与 FastDFS 同机部署时的本地存储根目录
```

---

## 4. 核心 API 使用指南

### 4.1 上传单文件 / 批量上传（`VpsClient`）

```java
@RestController
@RequestMapping("/api/file")
public class FileController {

    @Autowired
    private VpsClient vpsClient;

    // 上传图片（自动生成缩略图）或普通文件
    @PostMapping("/upload")
    public ResponseData<UploadResponse> upload(@RequestParam("file") MultipartFile file) {
        return ResponseData.success(vpsClient.uploadFile(file));
    }

    // 上传视频并尝试通过 FFmpeg 截取封面图（需本机安装 ffmpeg）
    @PostMapping("/upload-video")
    public ResponseData<UploadResponse> uploadVideo(@RequestParam("file") MultipartFile file) {
        return ResponseData.success(vpsClient.uploadFile(file, true));
    }

    // 批量上传
    @PostMapping("/batch-upload")
    public ResponseData<List<UploadResponse>> batchUpload(@RequestParam("files") MultipartFile[] files) {
        return ResponseData.success(vpsClient.batchUploadFile(files));
    }
}
```

### 4.2 本地文件上传与 FFmpeg 工具（`VpsUtil`）

```java
// 1. 仅允许上传位于 customizer.infra.vps.ffmpeg-tmp-path 目录下的本地文件（防止路径遍历）
UploadResponse resp = vpsClient.uploadFile("/opt/ffmpeg/tmp/cover_001.jpg", null);

// 2. 使用 FFmpeg 截取本地视频第 1 秒作为封面图（禁止传入 http/https/ftp/file 协议 URL）
String coverPath = VpsUtil.cutVideoCover("/data/fastdfs/00/00/demo.mp4", "/opt/ffmpeg/tmp/");
```

---

## 5. 安全与部署说明

- **路径遍历防护**：`VpsClient#uploadFile(String filePath, ThumbImage)` 强制校验 `filePath` 必须以 `customizer.infra.vps.ffmpeg-tmp-path` 开头，拒绝上传任意主机文件。
- **SSRF 与命令注入防护**：`VpsUtil#cutVideoCover` 通过 `ProcessBuilder` 参数数组直接调用 `ffmpeg`（不经 shell 拼接），并拒绝 `http://`、`https://`、`ftp://`、`file://` 等远程或伪协议路径。
- **同机 FFmpeg 截帧前提**：视频上传后截帧要求上传服务与 FastDFS 存储同机配置 `fdfs-base-path`（或直接对本地文件路径调用 `VpsUtil.cutVideoCover`），且宿主服务器已安装 `ffmpeg` 可执行程序。

---

## 6. 与其他模块协作

| 模块                       | 协作方式                                                               |
|--------------------------|--------------------------------------------------------------------|
| `ddf-common-s3`          | 如需接入 MinIO / AWS S3 / 阿里云 OSS / 腾讯云 COS 等对象存储，推荐使用 `ddf-common-s3` |
| `ddf-common-third-party` | 如需直接使用阿里云 OSS 原生 SDK，可引入 `ddf-common-third-party`                  |
| `ddf-common-core`        | 提供 `EnvironmentHelper` 与 `PreconditionUtil` 支撑                     |

---

## 7. FAQ

**Q1：FastDFS（`ddf-common-vps`）与云对象存储（`ddf-common-s3`）怎么选？**  
已有自建 FastDFS 集群选 `ddf-common-vps`；需要云原生对象存储、预签名 URL 或切换 MinIO / S3 / OSS / COS 选 `ddf-common-s3`。

**Q2：为什么 `VpsUtil.cutVideoCover` 传入 `http://...` 在线视频地址返回 `null`？**  
出于 SSRF 安全防护，`VpsUtil.cutVideoCover` 仅允许本地文件路径，已明确拒绝 `http://` / `https://` / `ftp://` / `file://` URL。请配置 `customizer.infra.vps.fdfs-base-path` 指向本机存储目录或先下载到受控临时目录后再截帧。

**Q3：服务器未安装 FFmpeg 会影响普通图片上传吗？**  
不会。普通图片与文件上传仅走 FastDFS 协议；仅在开启视频截帧（`cutVideoThumb = true`）时才会调用本机 `ffmpeg`。

---

## 8. 参考

- 源码：`config/VpsAutoConfiguration.java`、`config/VpsProperties.java`、`helper/VpsClient.java`、`util/VpsUtil.java`
- 源码：`dto/UploadRequest.java`、`dto/UploadResponse.java`
- FastDFS 文档：https://github.com/happyfish100/fastdfs
