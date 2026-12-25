# ddf-common-es

> Elasticsearch dependency-aggregator module (pure dependency POM, no custom Java classes or custom auto-configuration).
> Bundles Spring Boot's official `spring-boot-starter-data-elasticsearch` under `ddf-common-dependency` BOM version management
> for standard Spring Data Elasticsearch and Java API Client usage.

English · [简体中文](./README.zh-CN.md)

---

## 1. When to Use This Module

`ddf-common-es` solves **"centralized Elasticsearch starter dependency alignment across modules"**.

| Scenario                     | Typical Problem                                            | What This Module Provides                                                       |
|------------------------------|------------------------------------------------------------|---------------------------------------------------------------------------------|
| Multi-module ES adoption     | Each module declares ES starters with drifting versions    | Single dependency pulling `spring-boot-starter-data-elasticsearch` from the BOM |
| Full-text search & analytics | Need `ElasticsearchOperations` / `ElasticsearchRepository` | Standard Spring Data Elasticsearch auto-configuration and APIs                  |
| Logging stack freedom        | Hard-coded logging exclusions break Logback users          | Leaves logging choice open; pair with `ddf-common-log4j-bom` for global Log4j2  |

---

## 2. Maven Dependency

```xml
<dependency>
    <groupId>io.github.dongfangding</groupId>
    <artifactId>ddf-common-es</artifactId>
    <version>${ddf-common.version}</version>
</dependency>
```

Transitive dependency:

- `org.springframework.boot:spring-boot-starter-data-elasticsearch`

> **Log4j2 Tip**: This module intentionally does **not** hard-exclude `spring-boot-starter-logging`. If your application uses Log4j2 globally (e.g. with `ddf-common-log4j` or `ddf-common-starter-web`), import `ddf-common-log4j-bom` first in `<dependencyManagement>` so Logback is globally replaced without manual `<exclusions>`.

---

## 3. Minimum Configuration

Use standard Spring Boot **`spring.elasticsearch.*`** properties directly:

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

## 4. Core API Guide

Use standard Spring Data Elasticsearch `ElasticsearchRepository`, `ElasticsearchOperations`, and `ElasticsearchClient` directly:

### 4.1 Document & Repository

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

### 4.2 Index Management via `ElasticsearchOperations`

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

## 5. Interplay with Other Modules

| Module                  | How They Cooperate                                                                                |
|-------------------------|---------------------------------------------------------------------------------------------------|
| `ddf-common-dependency` | Manages Spring Boot and Elasticsearch client versions centrally                                   |
| `ddf-common-log4j-bom`  | Pair in `<dependencyManagement>` when using Log4j2 globally to drop `spring-boot-starter-logging` |

---

## 6. FAQ

**Q1: Does this module provide a custom `EsClient` or `ddf.elasticsearch.*` properties?**  
No. It is a pure dependency aggregator over Spring Boot 3.x's official `spring-boot-starter-data-elasticsearch` and standard `spring.elasticsearch.*` properties.

**Q2: Do I still need `RestHighLevelClient` on Spring Boot 3.x?**  
No. Spring Boot 3.x uses the official Elasticsearch Java API Client automatically via `spring-boot-starter-data-elasticsearch`.

---

## 7. References

- Module POM: `ddf-common-es/pom.xml`
- Spring Data Elasticsearch docs: https://docs.spring.io/spring-data/elasticsearch/reference/
