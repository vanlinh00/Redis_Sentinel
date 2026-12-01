# Redis Sentinel Guide

Redis Sentinel is a watchdog system that keeps Redis running if the main (primary) server crashes.

## 1. What It Does

* **Auto-failover:** Promotes a backup (replica) to become the new primary when the old one goes down.

* **Auto-discovery:** Points your app to the new primary automatically, so you do not change connection settings by hand.

## 2. How It Works

1. **Watch:** A group of Sentinels (usually 3 or more) regularly pings your primary and replicas to check if they are alive.

2. **Agree on downtime:** If the primary stops replying and enough Sentinels agree (quorum), they declare it down.

3. **Switch over:** Sentinels pick a healthy replica, promote it to primary, point other replicas to it, and tell your app where the new primary is.


## Roles of Each Service in Your Stack

- **redis-master (Primary / Master):** Handles read/write operations (depending on how your app routes reads) and replicates data changes to `redis-replica`.
- **redis-replica (Replica / Slave):** Keeps an asynchronous copy of `redis-master`'s data, can serve read traffic if configured, and acts as the failover candidate if `redis-master` fails.
- **sentinel-1, sentinel-2, sentinel-3 (Sentinels):** Monitor `redis-master`, `redis-replica`, and each other; vote on whether the master is down; promote `redis-replica` to master during failover; and tell clients (such as Spring Boot / Lettuce) which node is the current master.

### The Role of sentinel-1, sentinel-2, sentinel-3

- **Monitor:** Sentinels send `PING` checks every second. No reply in time = `SDOWN` (local suspicion).
- **Vote:** Sentinels ask each other (`SENTINEL is-master-down-by-addr`). If enough agree (quorum), it becomes `ODOWN` (confirmed down).
- **Promote:** Sentinels elect a leader, pick the best replica, run `REPLICAOF NO ONE` to make it the new master, and point other replicas to it.
- **Tell Spring Boot / Lettuce:** Lettuce asks Sentinels for `mymaster`'s address and listens for failover updates so writes go to the new primary.

## 3. How to Configure It in a Java (Spring Boot) Project

### Add Dependencies (`pom.xml`)

```
<dependencies>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-redis</artifactId>
  </dependency>
  <dependency>
    <groupId>io.github.resilience4j</groupId>
    <artifactId>resilience4j-spring-boot3</artifactId>
  </dependency>
</dependencies>

```

### Configure Sentinel & Retry (`application.yml`)

```
spring:
  data:
    redis:
      sentinel:
        master: mymaster
        nodes:
          - 127.0.0.1:26379
          - 127.0.0.1:26380
          - 127.0.0.1:26381
      timeout: 2s

resilience4j:
  retry:
    instances:
      redisRetry:
        max-attempts: 3
        wait-duration: 500ms
        retry-exceptions:
          - org.springframework.data.redis.RedisConnectionFailureException
          - io.lettuce.core.RedisCommandTimeoutException

```

### Handle Brief Failover Hiccups in Code

Wrap Redis calls with retry and fallback logic so brief connection drops during failover do not fail user requests immediately:

```
package com.example.sentinel;

import io.github.resilience4j.retry.annotation.Retry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class RedisCacheService {

  private static final Logger log = LoggerFactory.getLogger(RedisCacheService.class);
  private final StringRedisTemplate redisTemplate;

  public RedisCacheService(StringRedisTemplate redisTemplate) {
    this.redisTemplate = redisTemplate;
  }

  @Retry(name = "redisRetry", fallbackMethod = "fallbackGet")
  public String get(String key) {
    return redisTemplate.opsForValue().get(key);
  }

  @Retry(name = "redisRetry", fallbackMethod = "fallbackPut")
  public void put(String key, String value) {
    redisTemplate.opsForValue().set(key, value, Duration.ofMinutes(10));
  }

  private String fallbackGet(String key, Throwable ex) {
    log.warn("Redis read failed for key={}: {}", key, ex.getMessage());
    return null;
  }

  private void fallbackPut(String key, String value, Throwable ex) {
    log.warn("Redis write failed for key={}: {}", key, ex.getMessage());
  }
}

```
## 4. Lettuce Client Rules

Lettuce is a Redis client library that supports multiple Redis servers, depending on how those servers are set up.

This class sets extra connection rules for Lettuce (the Redis client in Spring Boot):

- `connectTimeout(2s)`: Give up if connecting to Redis takes more than 2 seconds.
- `keepAlive(true)`: Keep the network connection awake and check if it drops.
- `TimeoutOptions.enabled()`: Turn on command timeouts so slow commands don't hang forever.
- `REJECT_COMMANDS`: Fail fast right away if disconnected, instead of piling up commands in memory.
- `ReadFrom.REPLICA_PREFERRED`: Read data from a replica first when possible (writes still go to the primary).

```java
package com.example.sentinel;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.ReadFrom;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import java.time.Duration;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedisSentinelConfig {

  @Bean
  public LettuceClientConfigurationBuilderCustomizer lettuceClientConfigurationBuilderCustomizer() {
    SocketOptions socketOptions = SocketOptions.builder()
        .connectTimeout(Duration.ofSeconds(2))
        .keepAlive(true)
        .build();

    ClientOptions clientOptions = ClientOptions.builder()
        .socketOptions(socketOptions)
        .timeoutOptions(TimeoutOptions.enabled())
        .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
        .build();

    return builder -> builder
        .clientOptions(clientOptions)
        .readFrom(ReadFrom.REPLICA_PREFERRED);
  }
}
```

## 5. Failover Verification Demo

### Step 1: Initial State — All Nodes Running (`redis-master` on `6379`, `redis-replica` on `6380`)

![All Docker containers running](./image/Screenshot_2026-12-01_093850.png)

### Step 2: Query Primary Before Failover (`172.28.0.10:6379`)

![Postman primary check before failover](./image/Screenshot_2026-12-01_093915.png)

### Step 3: Stop `redis-master` to Trigger Sentinel Failover

![Docker containers after stopping redis-master](./image/Screenshot_2026-12-01_093931.png)

### Step 4: Query Primary After Failover (`172.28.0.11:6380`)

![Postman primary check after failover](./image/Screenshot_2026-12-01_093941.png)