# CLAUDE.md

## 模块简介

Elasticsearch 纯依赖聚合模块（无自定义 Java 源码与自定义自动配置），仅统一传递引入 Spring Boot 官方 `spring-boot-starter-data-elasticsearch`，版本由 `ddf-common-dependency` BOM 集中管控。

## 依赖清单

- `org.springframework.boot:spring-boot-starter-data-elasticsearch`

## 使用说明

### 配置

直接使用 Spring Boot 原生 `spring.elasticsearch.*` 配置：

```yaml
spring:
  elasticsearch:
    uris:
      - http://localhost:9200
```

### 数据访问

直接使用 Spring Data Elasticsearch 的 `ElasticsearchRepository`、`ElasticsearchOperations` 或官方 `ElasticsearchClient`。

## 注意事项

1. **无自定义封装类**：本模块不提供自定义配置属性或自定义客户端类，一切遵循 Spring Boot 3.x 官方 `spring-boot-starter-data-elasticsearch` 约定。
2. **日志栈解耦**：本模块 POM 不硬编码排除 `spring-boot-starter-logging`；业务工程若全量使用 Log4j2，请在 `<dependencyManagement>` 最前导入 `ddf-common-log4j-bom`。
