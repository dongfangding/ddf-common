# POM Architecture & Plugin Reuse

[English](./pom-architecture.md) | [中文](./pom-architecture.zh-CN.md)

This document explains the responsibilities and inheritance relationships of ddf-common's four POM modules, and how release plugins are maintained in a single place while being reused by internal modules and external consumers.

## Overview

```
ddf-common-parent (standalone pom, published to Central on release)
  ├─ revision / encoding / JDK / spring-boot.version properties (single source of truth)
  ├─ pluginManagement: maven-compiler-plugin (-parameters / lombok / configuration-metadata processor)
  ├─ flatten-maven-plugin (main build, materializes ${revision})
  └─ release profile: source / javadoc / gpg / central-publishing (single source of truth)
       │
       ├─ ddf-common (aggregator root pom, parent = ddf-common-parent)
       │    ├─ <modules>: ddf-common-parent, ddf-common-dependency, ddf-common-log4j-bom, and all business modules
       │    ├─ imports ddf-common-dependency BOM + internal optional baseline spring-cloud-context
       │    ├─ pluginManagement: spring-boot / enforcer / jar / dependency / surefire
       │    └─ business modules (core, mvc, redis ...) have parent = ddf-common
       │
       ├─ ddf-common-dependency (main BOM, parent = ddf-common-parent, pure dependencyManagement)
       │
       └─ ddf-common-log4j-bom (optional Log4j2 switch BOM, parent = ddf-common-parent, excludes spring-boot-starter-logging only)
```

## Responsibilities of the Four POMs

| pom                     | Responsibility                                                                                                                                                                                         | External role                                                                                                                 |
|-------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------|
| `ddf-common-parent`     | Unified compiler config (compiler + lombok/configuration-metadata processors), release plugins, flatten, shared metadata (license / scm / developers), release profile, `spring-boot.version` baseline | Optional: external projects inherit build config via `<parent>`                                                               |
| `ddf-common`            | Module aggregation, day-to-day pluginManagement, enforcer environment checks, internal optional baseline (`spring-cloud-context`)                                                                      | Published alongside business modules as their `<parent>` (not recommended for direct external inheritance)                    |
| `ddf-common-dependency` | Dependency version management (main BOM), including all public module coordinates                                                                                                                      | Main entry point for external version `import`                                                                                |
| `ddf-common-log4j-bom`  | Optional Log4j2 BOM: overrides `spring-boot-starter` to globally exclude `spring-boot-starter-logging`                                                                                                 | Optional: import before main BOM for full-project Log4j2 without per-dependency exclusions (see `ddf-common-log4j/README.md`) |

## Why the duplication problem is solved here

In the comparable spring-cloud-alibaba project, the release plugins (javadoc / gpg / flatten / central-publishing) are maintained twice — once in the root pom and once in the dependencies BOM — and the versions have already drifted (gpg 3.2.7 vs 3.2.8). The root cause: sca's BOM parent is locked by ecosystem convention to the official `spring-cloud-dependencies-parent`, so the two poms are not in a parent-child relationship, and Maven offers no mechanism to reuse `build/plugins` or `profiles` across unrelated poms.

ddf-common has no such constraint and uses the shared-parent approach: the release plugins and flatten are written once in `ddf-common-parent`, aligned with the latest upstream versions (gpg 3.2.8 / javadoc 3.12.0 / central-publishing 0.9.0), and obtained everywhere else through inheritance. There is no second copy.

## Two Ways to Consume Externally (Important)

### Option 1: import the BOM (dependency versions only)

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

### Option 2: inherit via parent (build / release config)

A hard constraint of the Maven model: **import scope only imports dependencyManagement; `build/plugins` and `profiles` are never transferred via import**. External projects that want to inherit the plugins defined here (compiler settings, flatten, release publishing capability) must use `ddf-common-parent` as their parent:

```xml
<parent>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-parent</artifactId>
    <version>boot3.5-2026.1</version>
    <relativePath/>
</parent>
```

Notes:

- The parent itself contains no dependencyManagement, so Option 1's BOM import is still needed for version management; the two options compose.
- Through pluginManagement, the parent provides unified compiler configuration (`-parameters` retention, lombok and spring-boot-configuration-processor as compile-time-only processors), so external projects get the same compilation behavior as this repository without declaring the compiler plugin themselves.
- The parent also carries the release profile (gpg signing + central-publishing). Projects that only deploy to a private repository should NOT inherit this parent (the same warning exists in `ddf-common-parent/pom.xml`), or simply never activate `-Prelease`.

## Publishing to Maven Central

```bash
mvn -Prelease clean deploy
```

- The release profile is defined in `ddf-common-parent` and applies to the whole reactor once activated.
- javadoc jar (doclint none) + gpg signing (verify phase) + central-publishing upload.
- `publishingServerId = snowball`, matching the server credentials in `settings.xml`.
- `autoPublish = false`: after deploy, log in to the Central portal and confirm the release manually.
- `excludeArtifacts`: `ddf-common-script`, `ddf-common-netty-broker`, `ddf-common-zookeeper`, `ddf-common-third-party`, `ddf-common-vps`, `ddf-common-es`, `ddf-common-mongo`, `ddf-common-websocket` (see [Public Module Policy](./public-module-policy.md)).
- flatten runs in the main build: poms published to the repository have `${revision}` materialized to a concrete version, so consumers never see the literal placeholder when resolving the parent or importing the BOM.

See [Publishing to Maven Central](./releasing-to-maven-central.md) and [Versioning & Release Policy](./versioning-and-release-policy.md).

## Maintenance Rules (Read Before Changing)

1. Release plugins (javadoc / gpg / central-publishing / flatten) AND the compiler configuration are maintained ONLY in `ddf-common-parent`. Do not copy them into the root pom or the BOM.
2. To bump the version, change the `revision` property in `ddf-common-parent` only (single source of truth for the whole repository); the same applies to `spring-boot.version`.
3. Never add `ddf-common-parent` to `excludeArtifacts`: the BOM's parent points to it, and Central must be able to resolve the same version of the parent when external users import the BOM, otherwise resolution fails.
4. Keep `ddf-common-dependency` and `ddf-common-log4j-bom` as pure dependencyManagement inheriting directly from `ddf-common-parent` (never `ddf-common`); do not add build / plugins to them.
5. Keep `ddf-common-parent` as the first entry in the aggregator's `<modules>` so the release reactor always includes it.
