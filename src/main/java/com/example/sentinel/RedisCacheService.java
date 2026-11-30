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