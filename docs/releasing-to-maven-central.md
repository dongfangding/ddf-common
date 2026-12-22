# Releasing To Maven Central

[English](./releasing-to-maven-central.md) | [中文](./releasing-to-maven-central.zh-CN.md)

This project is prepared for publishing through Sonatype Central Publisher Portal.

## Prerequisites

- Java 17
- Maven 3.9.6 or later
- A Sonatype Central account with permission for `io.github.dongfangding`
- GPG installed and configured for artifact signing
- `settings.xml` configured with the publishing server credentials referenced by the root `pom.xml`

## Local Verification

Run a compile check before release:

```bash
mvn -q -DskipTests compile
```

If you want a fuller verification pass:

```bash
mvn clean verify
```

## Release Build

Use the `release` profile to attach sources, Javadocs, signatures, and invoke the central publishing plugin:

```bash
mvn -Prelease clean deploy
```

Current development version:

- `boot3.5.16-2026.2-SNAPSHOT`

## GitHub Actions Secrets

If you use the repository workflow `.github/workflows/release-central.yml`, define these repository secrets:

- `MAVEN_USERNAME`
- `MAVEN_PASSWORD`
- `MAVEN_GPG_PRIVATE_KEY`
- `MAVEN_GPG_PASSPHRASE`

## Notes

- The root POM already declares the required project metadata for Maven Central.
- Child modules should keep clear `name` and `description` values because they are visible in repository indexes.
- `ddf-common-script`, `ddf-common-netty-broker`, `ddf-common-zookeeper`, `ddf-common-third-party`, `ddf-common-vps`, `ddf-common-es`, `ddf-common-mongo`, and `ddf-common-websocket` are currently excluded in `ddf-common-parent/pom.xml`'s `excludeArtifacts` and omitted from the default Central publishing set.
- If publishing credentials or GPG setup changes, update local `settings.xml` rather than committing secrets into the repository.
