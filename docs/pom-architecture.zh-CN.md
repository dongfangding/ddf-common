# POM 结构与插件复用

[English](./pom-architecture.md) | [中文](./pom-architecture.zh-CN.md)

本文说明 ddf-common 四个 pom 模块的职责分工、继承关系，以及发布插件如何在单点维护的同时被内部模块和外部消费方复用。

## 结构总览

```
ddf-common-parent（独立 pom，随 release 发布到 Central）
  ├─ revision / 编码 / JDK / spring-boot.version 属性（版本唯一来源）
  ├─ pluginManagement：maven-compiler-plugin（-parameters / lombok / 配置元数据 processor）
  ├─ flatten-maven-plugin（主构建，物化 ${revision}）
  └─ release profile：source / javadoc / gpg / central-publishing（单点维护）
       │
       ├─ ddf-common（聚合根 pom，parent = ddf-common-parent）
       │    ├─ <modules>：ddf-common-parent、ddf-common-dependency、ddf-common-log4j-bom 及全部业务模块
       │    ├─ import ddf-common-dependency BOM + 内部可选构建基线 spring-cloud-context
       │    ├─ pluginManagement：spring-boot / enforcer / jar / dependency / surefire
       │    └─ 业务模块（core、mvc、redis ...）parent = ddf-common
       │
       ├─ ddf-common-dependency（主 BOM，parent = ddf-common-parent，纯 dependencyManagement）
       │
       └─ ddf-common-log4j-bom（可选 Log4j2 切换 BOM，parent = ddf-common-parent，仅排除 spring-boot-starter-logging）
```

## 四个 pom 的职责

| pom                     | 职责                                                                                                                                | 对外角色                                                                    |
|-------------------------|-----------------------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------|
| `ddf-common-parent`     | 统一编译配置（compiler + lombok/配置元数据 processor）、发布插件、flatten、共享元数据（license / scm / developers）、release profile、`spring-boot.version` 基线 | 可选：外部项目作为 `<parent>` 继承构建配置                                             |
| `ddf-common`            | 聚合模块、日常构建 pluginManagement、enforcer 环境校验、仓库内部可选依赖基线（`spring-cloud-context`）                                                       | 随业务模块 `<parent>` 一并发布至 Central（不推荐外部直接继承）                               |
| `ddf-common-dependency` | 依赖版本管理（主 BOM），含全部对外公开模块坐标                                                                                                         | 对外版本管理 import 入口                                                        |
| `ddf-common-log4j-bom`  | 可选 Log4j2 切换 BOM：覆盖 `spring-boot-starter` 全局排除 `spring-boot-starter-logging`                                                      | 可选：全项目用 Log4j2 时置于主 BOM 前 import（详见 `ddf-common-log4j/README.zh-CN.md`） |

## 插件复用：为什么这里的重复问题已消除

spring-cloud-alibaba 的同类项目中，release 插件（javadoc / gpg / flatten / central-publishing）在根 pom 和 dependencies BOM 里各维护一份，且版本已经发生漂移（gpg 3.2.7 vs 3.2.8）。根因是 sca 的 BOM parent 被生态约定锁死为官方 `spring-cloud-dependencies-parent`，两个 pom 不构成父子关系，Maven 又没有任何跨 pom 复用 `build/plugins` 与 `profiles` 的机制。

ddf-common 没有此约束，采用共享 parent 方案：release 三件套与 flatten 只在 `ddf-common-parent` 写一份，版本对齐官方最新（gpg 3.2.8 / javadoc 3.12.0 / central-publishing 0.9.0），根 pom、BOM、业务模块全部通过继承获得，不存在第二份副本。

## 对外消费的两种姿势（重要）

### 方式一：import BOM（只管依赖版本）

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.dongfangding</groupId>
            <artifactId>ddf-common-dependency</artifactId>
            <version>boot3.5-2026.1</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

### 方式二：parent 继承（构建 / 发布配置）

Maven 模型约束：**import scope 只导入 dependencyManagement，`build/plugins` 与 `profiles` 永远不会随 import 传递**。外部项目若要继承本项目定义的插件（编译参数、flatten、release 发布能力），必须把 `ddf-common-parent` 作为 parent：

```xml
<parent>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-parent</artifactId>
    <version>boot3.5-2026.1</version>
    <relativePath/>
</parent>
```

注意：

- parent 本身不含 dependencyManagement，需要依赖版本管理时仍需按方式一 import BOM，两者可叠加使用。
- parent 通过 pluginManagement 提供统一编译配置（`-parameters` 保留参数名、lombok 与 spring-boot-configuration-processor 仅编译期参与），外部项目无需自行声明 compiler 插件即与本仓库编译行为一致。
- parent 会连带继承 release profile（gpg 签名 + central-publishing）。项目只部署到私服时，不要继承本 parent（`ddf-common-parent/pom.xml` 中已有同样提示），或不激活 `-Prelease`。

## 中央仓库发布

```bash
mvn -Prelease clean deploy
```

- release profile 定义在 `ddf-common-parent`，激活后对全 reactor 生效。
- javadoc jar（doclint none）+ gpg 签名（verify 阶段）+ central-publishing 推送。
- `publishingServerId = snowball`，对应 `settings.xml` 中的 server 凭据。
- `autoPublish = false`：deploy 后需登录 Central 门户手动确认发布。
- `excludeArtifacts`：`ddf-common-script`、`ddf-common-netty-broker`、`ddf-common-zookeeper`、`ddf-common-third-party`、`ddf-common-vps`、`ddf-common-es`、`ddf-common-mongo`、`ddf-common-websocket`（理由见 [公开模块策略](./public-module-policy.zh-CN.md)）。
- flatten 在主构建生效：发布到仓库的 pom 已把 `${revision}` 物化为具体版本，消费方解析 parent / import 时不会看到字面量。

详见 [发布到 Maven Central](./releasing-to-maven-central.zh-CN.md) 与 [版本与发布策略](./versioning-and-release-policy.zh-CN.md)。

## 维护约束（改动前必读）

1. release 插件（javadoc / gpg / central-publishing / flatten）与 compiler 编译配置只在 `ddf-common-parent` 维护，禁止在根 pom 或 BOM 里复制第二份。
2. 升版本只改 `ddf-common-parent` 的 `revision` 属性（全仓库唯一来源）；`spring-boot.version` 同理。
3. 不要把 `ddf-common-parent` 加入 `excludeArtifacts`：BOM 的 parent 指向它，外部 import BOM 时 Central 必须能解析到同版本 parent，否则解析失败。
4. `ddf-common-dependency` 与 `ddf-common-log4j-bom` 保持纯 dependencyManagement，直接继承 `ddf-common-parent`（不继承 `ddf-common`），不要往里放 build / plugins。
5. 保持 `ddf-common-parent` 在聚合根 `<modules>` 的首位，确保发布 reactor 包含它。
