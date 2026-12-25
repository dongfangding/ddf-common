# CLAUDE.md

## 模块简介

离线工具与内部脚本模块，包含基于 JavaFX 17 的桌面「文件工具箱」（6 个功能面板）、CLI 文件归档/重命名工具、基于 Apache POI 的 Excel 多语言 i18n 生成工具，以及本地中间件 Docker Compose / 日志配置参考模板。

## 核心组件

### 1. JavaFX 文件工具箱（`com.ddf.boot.common.script.file.dedup`）

入口类：`DedupApplication`（开发启动）与 `Launcher`（`jpackage` 打包入口）。主窗口左侧导航提供 6 个面板：

| 导航功能名    | UI 面板类                   | 核心服务 / 说明                                                              |
|----------|--------------------------|------------------------------------------------------------------------|
| 文件去重     | `ui.DedupPanel`          | `DedupService` / `DedupResult`：基于内容哈希扫描重复文件并保留优先级高的副本                  |
| 按拍摄时间归档  | `ui.PhotoArchivePanel`   | `FileRestore`：按文件拍摄/修改月份归档照片与媒体文件                                      |
| 监控视频文件归档 | `ui.VideoArchivePanel`   | `FileRestore`：归档整理监控录像文件                                               |
| 监控录像目录压缩 | `ui.FolderCompressPanel` | `FileRestore`：整理压缩监控录像目录                                               |
| 视频目录检测   | `ui.VideoDetectPanel`    | 检测视频目录异常与完整性                                                           |
| iOS 迁移专用 | `ui.IosMigrationPanel`   | `IosMigrationService`：按修改时间与类型（图片/视频）扫描预览 → 按月复制迁移 → 校验目标物理文件与大小后删除源文件 |

辅助服务：`SafeMoveService`（移动后校验目标存在）。

### 2. CLI 文件处理工具（`com.ddf.boot.common.script.file`）

| 类路径                                                      | 功能                                                        |
|----------------------------------------------------------|-----------------------------------------------------------|
| `com.ddf.boot.common.script.file.FileRestore`            | 命令行归档工具，支持 `month`（按月归档）、`video`（监控视频归档）、`compress`（目录压缩） |
| `com.ddf.boot.common.script.file.FileNamePrefixReplacer` | 递归批量替换文件名前缀及源文件内对应类名前缀                                    |

### 3. Apache POI Excel i18n 工具（`com.ddf.boot.common.script.i18n`）

| 类路径                                                                   | 功能                                                      |
|-----------------------------------------------------------------------|---------------------------------------------------------|
| `com.ddf.boot.common.script.i18n.ExcelLocalTranslatorHelper`          | 读取多语言翻译 Excel（`.xlsx`）并增量同步生成各语言 `messages*.properties` |
| `com.ddf.boot.common.script.i18n.ExcelLocalTranslatorHelperToDeckApi` | 读取多语言翻译 Excel 并生成 `biz_messages*.properties`            |

### 4. 配置与部署模板（`src/main/resources`）

- `middleware-compose/`：本地开发中间件 Docker Compose 编排与配置（MySQL、Redis、Nacos、MongoDB、Elasticsearch、RocketMQ、ZooKeeper、MinIO、Nginx、Prometheus/Grafana）
- `log4j/`、`logback/`：日志配置模板与说明文档

## 运行与打包

```bash
# 启动 JavaFX 文件工具箱
mvn javafx:run -pl ddf-common-script

# 打包分发目录（输出 target/ddf-common-script-dist/）
mvn clean package -pl ddf-common-script -DskipTests

# 使用 jpackage 打包原生可执行程序（需在对应操作系统平台执行）
jpackage --input ddf-common-script/target/ddf-common-script-dist \
  --main-jar ddf-common-script.jar \
  --main-class com.ddf.boot.common.script.file.dedup.Launcher \
  --name DupTool --type app-image --dest .out

# CLI 模式执行文件归档（不启动 GUI）
java -cp ddf-common-script/target/classes \
  com.ddf.boot.common.script.file.FileRestore month <源目录(逗号分隔)> <输出目录>
```

## 注意事项

1. **iOS 迁移安全约束**：`IosMigrationService.validateTargetDirectory` 会拒绝目标目录等于源目录、目标目录位于源目录内部、或源目录直接是目标目录的月份子目录（`yyyyMM`）；删除源文件前逐个校验目标存在、非同一物理文件（`!Files.isSameFile`）且大小一致，任一不通过则整批中止不删除任何文件。
2. **跨文件系统 mtime 容差**：FAT32/exFAT/SMB 存在 2 秒时间戳精度差异，`IosMigrationService#copy` 容忍 `<= 2000ms` 差异且对只读属性导致的 `setLastModifiedTime` 失败仅记录告警不回滚已完成复制。
3. **非 Spring Boot Starter**：本模块为独立离线工具与脚本模块，不注册 Spring Boot 自动配置，请勿将其直接作为业务服务运行时依赖引入。
