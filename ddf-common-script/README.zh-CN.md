# ddf-common-script

> 开发辅助与离线工具模块。内置基于 **JavaFX 17** 的桌面「文件工具箱」（6 个功能面板，含最新「iOS 迁移专用」面板）、CLI 文件归档/重命名工具、基于 Apache POI 的 Excel 多语言 i18n 生成工具，以及本地中间件 Docker Compose 与日志配置模板。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-script` 是面向开发与个人/团队离线数据整理的独立工具模块，**不注册任何 Spring Boot 自动配置**，也不纳入任何业务 starter。

| 能力域               | 核心组件                                                         | 解决的问题                                                          |
|-------------------|--------------------------------------------------------------|----------------------------------------------------------------|
| JavaFX 桌面「文件工具箱」  | `DedupApplication` / `Launcher`（6 个功能面板）                     | 图形化完成文件去重、照片/监控视频归档、目录压缩、视频检测与 **iOS 媒体按月安全迁移**                |
| CLI 文件归档与批量重命名    | `FileRestore`、`FileNamePrefixReplacer`                       | 无 GUI 命令行批量按月归档、监控目录压缩、递归替换文件/类名前缀                             |
| Excel 多语言 i18n 生成 | `ExcelLocalTranslatorHelper` / `...ToDeckApi`                | 基于 Apache POI 读取 `.xlsx` 翻译表并增量生成 `messages*.properties`       |
| 本地中间件与日志参考模板      | `src/main/resources/middleware-compose/`、`log4j/`、`logback/` | 一键拉起本地 MySQL / Redis / Nacos / Mongo / ES / RocketMQ / MinIO 等 |

> **注意**：本模块默认不在 Maven Central 发布集合中（见根 `pom.xml` 的 `excludeArtifacts`），仅用于本地构建、打包桌面程序或命令行运行，请勿作为线上业务服务依赖引入。

---

## 2. 模块组件清单

### 2.1 JavaFX 文件工具箱（`com.ddf.boot.common.script.file.dedup`）

主窗口左侧导航提供 **6 个功能面板**：

| 导航面板         | UI 类                     | 核心服务 / 能力说明                                                                    |
|--------------|--------------------------|--------------------------------------------------------------------------------|
| 文件去重         | `ui.DedupPanel`          | `DedupService` / `DedupResult`：基于内容哈希扫描重复文件，按优先级保留主副本并支持安全清理                   |
| 按拍摄时间归档      | `ui.PhotoArchivePanel`   | `FileRestore`：按照片/媒体拍摄或修改月份（`yyyyMM`）归档整理                                      |
| 监控视频文件归档     | `ui.VideoArchivePanel`   | `FileRestore`：批量归档整理监控录像文件                                                     |
| 监控录像目录压缩     | `ui.FolderCompressPanel` | `FileRestore`：归并压缩零散监控录像目录                                                     |
| 视频目录检测       | `ui.VideoDetectPanel`    | 检测视频目录异常文件与结构完整性                                                               |
| **iOS 迁移专用** | `ui.IosMigrationPanel`   | `IosMigrationService`：按修改时间与媒体类型（图片/视频）扫描预览 → 按月复制迁移 → 校验目标物理文件与字节大小一致后批量删除源文件 |

辅助服务：`SafeMoveService`（移动文件后校验目标落盘存在）。

### 2.2 CLI 文件工具（`com.ddf.boot.common.script.file`）

- `FileRestore`：命令行入口，支持 `month`（按月归档）、`video`（监控视频归档）、`compress`（目录压缩）三种子命令。
- `FileNamePrefixReplacer`：递归批量替换文件名前缀及 Java 源文件内对应的类名前缀。

### 2.3 Apache POI Excel i18n 工具（`com.ddf.boot.common.script.i18n`）

- `ExcelLocalTranslatorHelper`：读取多语言翻译 `.xlsx` 并增量同步生成各语言 `messages*.properties`。
- `ExcelLocalTranslatorHelperToDeckApi`：读取多语言翻译 `.xlsx` 并生成 `biz_messages*.properties`。

### 2.4 本地中间件与配置模板（`src/main/resources`）

- `middleware-compose/`：MySQL、Redis、Nacos、MongoDB、Elasticsearch、RocketMQ、ZooKeeper、MinIO、Nginx、Prometheus/Grafana 的 Docker Compose 编排模板。
- `log4j/`、`logback/`：日志配置参考模板与说明文档。

---

## 3. 运行与打包指南

### 3.1 启动 JavaFX 桌面工具箱

```bash
mvn javafx:run -pl ddf-common-script
```

### 3.2 打包分发目录与原生桌面可执行程序（`jpackage`）

```bash
# 1. 构建分发目录（输出到 ddf-common-script/target/ddf-common-script-dist/）
mvn clean package -pl ddf-common-script -DskipTests

# 2. 使用 JDK 17+ jpackage 打成当前操作系统的原生应用
jpackage --input ddf-common-script/target/ddf-common-script-dist \
  --main-jar ddf-common-script.jar \
  --main-class com.ddf.boot.common.script.file.dedup.Launcher \
  --name DupTool --type app-image --dest .out
```

### 3.3 命令行执行文件归档（无 GUI）

```bash
java -cp ddf-common-script/target/classes \
  com.ddf.boot.common.script.file.FileRestore month <源目录(逗号分隔)> <输出目录>
```

---

## 4. iOS 迁移面板安全机制

`IosMigrationService` 面向手机相册导出目录的跨盘/NAS 整理场景，内置严格的数据安全保护：

1. **目录嵌套防自毁校验**：`validateTargetDirectory` 会拒绝目标目录等于源目录、目标目录位于源目录内部、或源目录直接作为目标目录的月份子目录（`yyyyMM`），避免边复制边删除误伤目标文件。
2. **先全量校验再删除**：复制后在删除源文件前，逐个校验目标文件存在、与源文件**不是同一物理文件**（`!Files.isSameFile`）且文件字节大小完全一致；任一校验失败即整批中止，**不删除任何源文件**。
3. **跨文件系统 mtime 容差**：兼容 FAT32 / exFAT / SMB 2 秒时间戳精度差异（容忍 `<= 2000ms`），且对只读属性引起的 `setLastModifiedTime` 失败仅记录告警，不误判为复制失败。

---

## 5. FAQ

**Q1：为什么不能把 `ddf-common-script` 作为业务服务的 Maven 依赖？**  
本模块包含 JavaFX GUI、Apache POI 及本地脚本依赖，无 Spring Boot 自动配置，仅定位为开发者本地桌面/命令行工具。

**Q2：`jpackage` 打包为什么要用 `Launcher` 而不是 `DedupApplication`？**  
在非模块化 classpath 下直接以继承 `javafx.application.Application` 的类作为 `Main-Class` 启动会被 JavaFX 运行时拒绝，通过 `Launcher.main` 间接拉起 `DedupApplication` 可兼容 fat-jar 与 `jpackage`。

---

## 6. 参考

- 源码：`file/dedup/DedupApplication.java`、`file/dedup/Launcher.java`、`file/dedup/IosMigrationService.java`、`file/dedup/ui/IosMigrationPanel.java`
- 源码：`file/FileRestore.java`、`file/FileNamePrefixReplacer.java`、`i18n/ExcelLocalTranslatorHelper.java`
- 模块指南：[CLAUDE.md](./CLAUDE.md)
