# ddf-common-vps

> File, image, and video cover processing module built on FastDFS and FFmpeg. Provides `VpsClient`
> for image upload with thumbnails, batch uploads, and video frame-capture uploads, plus `VpsUtil`
> for safe local FFmpeg thumbnail extraction and FastDFS physical path resolution.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-vps` solves **"FastDFS file storage with image thumbnailing and video cover extraction"**.

| Scenario                     | Typical Problem                                            | What This Module Provides                                                          |
|------------------------------|------------------------------------------------------------|------------------------------------------------------------------------------------|
| Image upload & thumbnails    | Uploaded images need automatic resized thumbnails          | `VpsClient` detects image extensions via `fastdfs-client` and generates thumbnails |
| Batch file upload            | Multi-file form submissions                                | `VpsClient#batchUploadFile(MultipartFile[])`                                       |
| Video upload & cover capture | Extract a cover frame automatically after video upload     | `VpsClient#uploadFile(file, true)` + `VpsUtil#cutVideoCover`                       |
| Built-in security guards     | Local file uploads and FFmpeg invocations carry risks      | Blocks arbitrary-path traversal and rejects remote URLs (SSRF) via `ProcessBuilder` |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-vps</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

Dependency boundary notes:

- Pulls `com.github.tobato:fastdfs-client` (with `logback-classic` excluded) and `ddf-common-core`
- `spring-boot-starter-web` is declared `<optional>true</optional>`, so non-web services do not pull in a Servlet container; web services calling `MultipartFile` overloads provide it themselves

---

## 3. Minimum Configuration

Module-specific settings use **`customizer.infra.vps`** (`VpsProperties`), while FastDFS client settings use `fastdfs-client`'s native **`fdfs.*`** prefix:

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
      ffmpeg-tmp-path: /opt/ffmpeg/tmp/    # Temp directory for FFmpeg covers & whitelist for local uploads
      fdfs-base-path: /data/fastdfs        # Optional: local FastDFS storage root when co-located
```

---

## 4. Core API Guide

### 4.1 Single & Batch Uploads (`VpsClient`)

```java
@RestController
@RequestMapping("/api/file")
public class FileController {

    @Autowired
    private VpsClient vpsClient;

    // Upload an image (auto-generates thumbnail) or general file
    @PostMapping("/upload")
    public ResponseData<UploadResponse> upload(@RequestParam("file") MultipartFile file) {
        return ResponseData.success(vpsClient.uploadFile(file));
    }

    // Upload a video and attempt FFmpeg cover extraction (requires local ffmpeg)
    @PostMapping("/upload-video")
    public ResponseData<UploadResponse> uploadVideo(@RequestParam("file") MultipartFile file) {
        return ResponseData.success(vpsClient.uploadFile(file, true));
    }

    // Batch upload
    @PostMapping("/batch-upload")
    public ResponseData<List<UploadResponse>> batchUpload(@RequestParam("files") MultipartFile[] files) {
        return ResponseData.success(vpsClient.batchUploadFile(files));
    }
}
```

### 4.2 Local File Upload & FFmpeg Utility (`VpsUtil`)

```java
// 1. Only local files inside customizer.infra.vps.ffmpeg-tmp-path are permitted (prevents path traversal)
UploadResponse resp = vpsClient.uploadFile("/opt/ffmpeg/tmp/cover_001.jpg", null);

// 2. Capture a frame at second 1 from a local video file (remote http/https/ftp/file URLs are rejected)
String coverPath = VpsUtil.cutVideoCover("/data/fastdfs/00/00/demo.mp4", "/opt/ffmpeg/tmp/");
```

---

## 5. Security & Deployment Notes

- **Path-traversal guard**: `VpsClient#uploadFile(String filePath, ThumbImage)` requires `filePath` to start with `customizer.infra.vps.ffmpeg-tmp-path`, rejecting arbitrary host file uploads.
- **SSRF & command-injection guard**: `VpsUtil#cutVideoCover` invokes `ffmpeg` via a `ProcessBuilder` argument array (no shell interpolation) and rejects `http://`, `https://`, `ftp://`, and `file://` URLs.
- **Local FFmpeg requirement**: Video cover capture requires `ffmpeg` installed on the host and local file access (e.g. co-located `fdfs-base-path` or a local temp file).

---

## 6. Interplay with Other Modules

| Module                   | How They Cooperate                                                                            |
|--------------------------|-----------------------------------------------------------------------------------------------|
| `ddf-common-s3`          | Prefer `ddf-common-s3` for MinIO, AWS S3, Alibaba Cloud OSS, or Tencent Cloud COS object storage |
| `ddf-common-third-party` | Provides native Alibaba Cloud OSS SDK integration when S3 compatibility is not desired        |
| `ddf-common-core`        | Supplies `EnvironmentHelper` and `PreconditionUtil`                                           |

---

## 7. FAQ

**Q1: Should I choose `ddf-common-vps` (FastDFS) or `ddf-common-s3`?**  
Use `ddf-common-vps` if you operate an existing FastDFS cluster; choose `ddf-common-s3` for S3-compatible cloud storage, presigned URLs, or MinIO/OSS/COS portability.

**Q2: Why does `VpsUtil.cutVideoCover` return `null` for an `http://...` video URL?**  
To prevent SSRF attacks, `VpsUtil.cutVideoCover` allows local filesystem paths only and rejects `http://`, `https://`, `ftp://`, and `file://` URLs. Configure `customizer.infra.vps.fdfs-base-path` or stage the file locally before extracting a cover frame.

**Q3: Does missing FFmpeg break regular image uploads?**  
No. Image and file uploads use FastDFS directly; `ffmpeg` is invoked only when video cover capture (`cutVideoThumb = true`) is used.

---

## 8. References

- Source: `config/VpsAutoConfiguration.java`, `config/VpsProperties.java`, `helper/VpsClient.java`, `util/VpsUtil.java`
- Source: `dto/UploadRequest.java`, `dto/UploadResponse.java`
- FastDFS docs: https://github.com/happyfish100/fastdfs
