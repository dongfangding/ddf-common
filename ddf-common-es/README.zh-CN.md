# ddf-common-es

> Elasticsearch 依赖集成模块（纯依赖聚合，无自定义 Java 源码与自定义自动配置）。统一引入 Spring Boot 官方 `spring-boot-starter-data-elasticsearch`，版本由 `ddf-common-dependency` BOM 集中管控，便于各业务模块开箱接入 Spring Data Elasticsearch 与官方 Java API Client。

[English](./README.md) · 简体中文

---

## 1. 适用场景

`ddf-common-es` 解决的是 **「多业务模块统一管理 Elasticsearch Spring Boot Starter 依赖版本」** 问题。

| 场景       | 典型问题                                                       | 模块提供的能力                                                  |
|----------|------------------------------------------------------------|----------------------------------------------------------|
| 多模块共用 ES | 各业务模块各自声明 ES 依赖，版本容易漂移                                     | 统一聚合 `spring-boot-starter-data-elasticsearch`，由 BOM 管控版本 |
| 全文检索业务   | 需要使用 `ElasticsearchOperations` / `ElasticsearchRepository` | 直接使用 Spring Data Elasticsearch 标准自动配置与 API               |
| 日志栈解耦    | 不强制排除 `spring-boot-starter-logging`                        | 保留使用 Logback 的自由；需全局切换 Log4j2 时搭配 `ddf-common-log4j-bom` |

---

## 2. 依赖引入

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-es</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

传递依赖：

- `org.springframework.boot:spring-boot-starter-data-elasticsearch`

> **Log4j2 提示**：本模块不硬编码排除 `spring-boot-starter-logging`。如果业务工程全量采用 Log4j2（如同时引入了 `ddf-common-log4j` 或 `ddf-common-starter-web`），请在 `<dependencyManagement>` 最前 import `ddf-common-log4j-bom` 以统一屏蔽 Logback，无需在每个模块手动写 `<exclusions>`。

---

## 3. 最小化配置

直接使用 Spring Boot 原生 **`spring.elasticsearch.*`** 配置即可：

```yaml
spring:
  elasticsearch:
    uris:
      - http://localhost:9200
    username: elastic
    password: your-password
    connection-timeout: 5s
    socket-timeout: 30s
```

---

## 4. 核心 API 使用指南

引入后可直接使用 Spring Data Elasticsearch 的 `ElasticsearchRepository` 与 `ElasticsearchOperations`（以及底层 `ElasticsearchClient`）：

### 4.1 声明文档与 Repository

```java
@Document(indexName = "products")
@Data
public class ProductDocument {

    @Id
    private String id;

    @Field(type = FieldType.Text)
    private String name;

    @Field(type = FieldType.Double)
    private BigDecimal price;
}

public interface ProductRepository extends ElasticsearchRepository<ProductDocument, String> {
    List<ProductDocument> findByNameContaining(String name);
}
```

### 4.2 使用 `ElasticsearchOperations` 管理索引与查询

```java
@Service
@RequiredArgsConstructor
public class ProductSearchService {

    private final ElasticsearchOperations elasticsearchOperations;

    public boolean ensureIndex() {
        IndexOperations indexOps = elasticsearchOperations.indexOps(ProductDocument.class);
        if (!indexOps.exists()) {
            indexOps.createWithMapping();
        }
        return indexOps.exists();
    }
}
```

---

## 5. 与其他模块协作

| 模块                      | 协作方式                                                                 |
|-------------------------|----------------------------------------------------------------------|
| `ddf-common-dependency` | 统一声明 Spring Boot / ES 客户端版本                                          |
| `ddf-common-log4j-bom`  | 与 `ddf-common-log4j` 组合使用时，通过 BOM 统一排除 `spring-boot-starter-logging` |

---

## 6. FAQ

**Q1：本模块是否包含自定义的 `EsClient` 或 `ddf.elasticsearch.*` 配置？**  
不包含。本模块是轻量纯依赖聚合模块，直接复用 Spring Boot 3.x 官方 `spring-boot-starter-data-elasticsearch` 与 `spring.elasticsearch.*` 配置，避免重复造轮子。

**Q2：Spring Boot 3.x 是否还需要 `RestHighLevelClient`？**  
不需要。Spring Boot 3.x 已全面迁移至新版 Elasticsearch Java API Client，本模块通过 `spring-boot-starter-data-elasticsearch` 自动引入。

---

## 7. 参考

- 模块定义：`ddf-common-es/pom.xml`
- Spring Data Elasticsearch 文档：https://docs.spring.io/spring-data/elasticsearch/reference/
