# ddf-common-script

> Developer offline utilities and scripts module. Includes a **JavaFX 17** desktop "File Toolbox"
> (6 panels, including the new **iOS Migration** panel), CLI file archiving/renaming utilities,
> Apache POI Excel multi-language i18n generators, and local middleware Docker Compose / logging templates.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-script` is a standalone offline utility module for developers and local media/data workflows.
It registers **no Spring Boot auto-configuration** and is excluded from all starters and Maven Central publishing.

| Area                             | Core Components                                                | Purpose                                                                                                                         |
|----------------------------------|----------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------|
| JavaFX Desktop File Toolbox      | `DedupApplication` / `Launcher` (6 panels)                     | GUI deduplication, photo/surveillance video archiving, folder compression, video validation, and **safe monthly iOS migration** |
| CLI File Archiving & Renaming    | `FileRestore`, `FileNamePrefixReplacer`                        | Headless CLI monthly archiving, video archiving, folder compression, recursive file/class prefix replacement                    |
| Excel i18n Property Generators   | `ExcelLocalTranslatorHelper` / `...ToDeckApi`                  | Read `.xlsx` translation workbooks via Apache POI and incrementally generate `messages*.properties`                             |
| Local Middleware & Log Templates | `src/main/resources/middleware-compose/`, `log4j/`, `logback/` | Docker Compose stacks (MySQL, Redis, Nacos, MongoDB, ES, RocketMQ, ZK, MinIO, etc.) and log configs                             |

> **Note**: Excluded from Maven Central deployment (`excludeArtifacts` in root `pom.xml`). Do **not** add this module as a runtime dependency of production services.

---

## 2. Module Components

### 2.1 JavaFX File Toolbox (`com.ddf.boot.common.script.file.dedup`)

The left navigation sidebar provides **6 panels**:

| Panel             | UI Class                 | Core Service / Capabilities                                                                                                                         |
|-------------------|--------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------|
| File Dedup        | `ui.DedupPanel`          | `DedupService` / `DedupResult`: content-hash duplicate scan keeping higher-priority copies                                                          |
| Photo Archive     | `ui.PhotoArchivePanel`   | `FileRestore`: archive photos/media into `yyyyMM` folders by capture/modified date                                                                  |
| Video Archive     | `ui.VideoArchivePanel`   | `FileRestore`: archive surveillance video files                                                                                                     |
| Folder Compress   | `ui.FolderCompressPanel` | `FileRestore`: consolidate and compress scattered surveillance video folders                                                                        |
| Video Detect      | `ui.VideoDetectPanel`    | Inspect video directories for anomalies and structural integrity                                                                                    |
| **iOS Migration** | `ui.IosMigrationPanel`   | `IosMigrationService`: scan & preview by mtime/media type (image/video) → monthly copy → verify physical target & size before batch source deletion |

Supporting utility: `SafeMoveService` (verifies destination existence after moving files).

### 2.2 CLI File Utilities (`com.ddf.boot.common.script.file`)

- `FileRestore`: CLI entrypoint supporting `month` (monthly archiving), `video` (surveillance video archiving), and `compress` (directory compression).
- `FileNamePrefixReplacer`: Recursively renames filename prefixes and corresponding class-name prefixes inside source files.

### 2.3 Apache POI Excel i18n Generators (`com.ddf.boot.common.script.i18n`)

- `ExcelLocalTranslatorHelper`: Reads multi-language `.xlsx` sheets and incrementally generates `messages*.properties`.
- `ExcelLocalTranslatorHelperToDeckApi`: Generates `biz_messages*.properties` from `.xlsx` sheets.

### 2.4 Local Middleware & Config Templates (`src/main/resources`)

- `middleware-compose/`: Ready-to-use Docker Compose setups for MySQL, Redis, Nacos, MongoDB, Elasticsearch, RocketMQ, ZooKeeper, MinIO, Nginx, and Prometheus/Grafana.
- `log4j/`, `logback/`: Reference logging templates and notes.

---

## 3. Running & Packaging

### 3.1 Launch the JavaFX Desktop App

```bash
mvn javafx:run -pl ddf-common-script
```

### 3.2 Package Distribution & Native App Image (`jpackage`)

```bash
# 1. Build distribution folder (ddf-common-script/target/ddf-common-script-dist/)
mvn clean package -pl ddf-common-script -DskipTests

# 2. Package as a native desktop app using JDK 17+ jpackage
jpackage --input ddf-common-script/target/ddf-common-script-dist \
  --main-jar ddf-common-script.jar \
  --main-class com.ddf.boot.common.script.file.dedup.Launcher \
  --name DupTool --type app-image --dest .out
```

### 3.3 Run Headless CLI Archiving

```bash
java -cp ddf-common-script/target/classes \
  com.ddf.boot.common.script.file.FileRestore month <sourceDirs(comma-separated)> <outputDir>
```

---

## 4. iOS Migration Safety Guarantees

`IosMigrationService` is hardened for cross-drive / NAS photo & video migrations:

1. **Nested-directory guard**: `validateTargetDirectory` rejects targets equal to the source directory, nested inside the source directory, or where the source directory is directly a `yyyyMM` child of the target directory.
2. **Verify-before-delete**: Before deleting any source file, every migrated entry is checked to confirm the destination exists, is **not the same physical file** (`!Files.isSameFile`), and matches exact byte size. Any single check failure aborts the batch without deleting any source files.
3. **Cross-filesystem mtime tolerance**: Tolerates up to `<= 2000ms` timestamp granularity differences on FAT32/exFAT/SMB, and logs read-only `setLastModifiedTime` failures as warnings without failing an already completed copy.

---

## 5. FAQ

**Q1: Why shouldn't `ddf-common-script` be added to business services?**  
It bundles JavaFX GUI, Apache POI, and offline script dependencies with no Spring Boot auto-configuration; it is strictly a local desktop/CLI utility module.

**Q2: Why does `jpackage` use `Launcher` instead of `DedupApplication` as `--main-class`?**  
Launching a subclass of `javafx.application.Application` directly on the non-modular classpath fails the JavaFX runtime launcher check. Delegating through `Launcher.main` ensures compatibility with fat JARs and `jpackage`.

---

## 6. References

- Source: `file/dedup/DedupApplication.java`, `file/dedup/Launcher.java`, `file/dedup/IosMigrationService.java`, `file/dedup/ui/IosMigrationPanel.java`
- Source: `file/FileRestore.java`, `file/FileNamePrefixReplacer.java`, `i18n/ExcelLocalTranslatorHelper.java`
- Module guide: [CLAUDE.md](./CLAUDE.md)
