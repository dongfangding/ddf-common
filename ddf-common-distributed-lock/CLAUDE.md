# CLAUDE.md

## 模块简介

提供分布式锁功能，支持 Redis（Redisson）和 Zookeeper（Curator）两种独立实现；`org.redisson:redisson` 在 `pom.xml` 中声明为 `<optional>true</optional>`，仅使用 ZK 锁时不会强拉 Redis/Redisson 依赖。

## 核心类

| 类路径                                                                     | 功能                                                                              |
|-------------------------------------------------------------------------|---------------------------------------------------------------------------------|
| `com.ddf.boot.common.lock.DistributedLock`                              | 分布式锁统一接口（含函数式回调 `BusinessHandler<R>`）                                           |
| `com.ddf.boot.common.lock.redis.impl.RedisDistributedLock`              | Redis 分布式锁实现（Bean 名 `redisDistributedLock`）                                     |
| `com.ddf.boot.common.lock.redis.config.RedisLockConfiguration`          | Redis 锁自动配置（`@ConditionalOnClass` + `@ConditionalOnBean(RedissonClient.class)`） |
| `com.ddf.boot.common.lock.redis.config.DistributedLockRedisProperties`  | Redis 锁配置（`customizer.infra.distributed.lock.redis`）                            |
| `com.ddf.boot.common.lock.zk.impl.ZookeeperDistributedLock`             | ZK 分布式锁实现（Bean 名 `zookeeperDistributedLock`）                                    |
| `com.ddf.boot.common.lock.zk.config.DistributedLockZookeeperProperties` | ZK 锁配置（`customizer.infra.distributed.lock.zookeeper`）                           |

## 使用说明

### 1. 注入与调用

```java
@Autowired
@Qualifier("redisDistributedLock")
private DistributedLock distributedLock;

// 阻塞获取锁（不指定 leaseTime 时 Redisson 自动开启看门狗续期）
OrderVO order = distributedLock.lockWork(
    "lock:order:" + orderId,
    () -> orderService.processOrder(orderId),
    null
);

// 非阻塞尝试获取锁（最多等待 5 秒）
ResponseData<Void> resp = distributedLock.tryLock(
    "lock:stock:" + productId,
    5,
    TimeUnit.SECONDS,
    () -> {
        stockService.decrease(productId, count);
        return ResponseData.success();
    },
    () -> ResponseData.failure(BaseErrorCallbackCode.REQUEST_TOO_MANY)
);

// 阻塞获取锁并指定显式租约（30 秒后强制释放，关闭看门狗）
distributedLock.lockWork("lock:payment:" + orderId, 30, TimeUnit.SECONDS,
    () -> paymentService.process(orderId), null);
```

### 2. ZK 锁使用

```java
@Autowired
@Qualifier("zookeeperDistributedLock")
private DistributedLock zkLock;

// ZK 锁路径必须以 / 开头
zkLock.lockWork("/resource/" + id, () -> process(id), null);
```

## 配置说明

```yaml
customizer:
  infra:
    distributed:
      lock:
        redis:
          enable: true                     # 需同时存在 RedissonClient Bean（如引入 ddf-common-redis）
        zookeeper:
          enable: true
          connect-string: "127.0.0.1:2181"
          root: "/distributed_lock"
          session-timeout-ms: 60000
          connection-timeout-ms: 10000
          retry-count: 3
          elapsed-time-ms: 2000
```

## 注意事项

1. **依赖边界**：`redisson` 为 `<optional>true</optional>`；使用 Redis 锁时需由业务工程引入 `ddf-common-redis`（或提供 `RedissonClient` Bean），纯 ZK 锁可零 Redisson 独立使用。
2. **锁 Key 规范**：Redis 锁使用 `:` 分隔，ZK 锁必须以 `/` 开头。
3. **释放安全**：两种实现均在 `finally` 中释放锁且仅记录错误日志不覆盖业务异常；Redis 锁会检查 `isHeldByCurrentThread()`。
