package com.example.sentinel;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.sentinel.api.StatefulRedisSentinelConnection;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/redis")
public class RedisPrimaryController {

  private final RedisConnectionFactory connectionFactory;
  private final String masterName;

  public RedisPrimaryController(
      RedisConnectionFactory connectionFactory,
      @Value("${spring.data.redis.sentinel.master:mymaster}") String masterName) {
    this.connectionFactory = connectionFactory;
    this.masterName = masterName;
  }

  @GetMapping("/primary")
  public ResponseEntity<Map<String, Object>> getCurrentPrimary() {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("masterName", masterName);

    // 1. Ask Sentinel directly for the active master host and port
    if (connectionFactory instanceof LettuceConnectionFactory lettuceFactory
        && lettuceFactory.getSentinelConfiguration() != null) {

      List<String> sentinelNodes = lettuceFactory.getSentinelConfiguration()
          .getSentinels()
          .stream()
          .map(node -> node.getHost() + ":" + node.getPort())
          .toList();
      result.put("configuredSentinels", sentinelNodes);

      RedisURI.Builder uriBuilder = RedisURI.builder().withSentinelMasterId(masterName);
      lettuceFactory.getSentinelConfiguration().getSentinels().forEach(node ->
          uriBuilder.withSentinel(node.getHost(), node.getPort())
      );

      RedisClient sentinelClient = lettuceFactory.getClientResources() != null
          ? RedisClient.create(lettuceFactory.getClientResources(), uriBuilder.build())
          : RedisClient.create(uriBuilder.build());

      try (StatefulRedisSentinelConnection<String, String> sentinelConn = sentinelClient.connectSentinel()) {
        SocketAddress addr = sentinelConn.sync().getMasterAddrByName(masterName);
        if (addr instanceof InetSocketAddress masterAddr) {
          result.put("primaryHost", masterAddr.getHostString());
          result.put("primaryPort", masterAddr.getPort());
        }
      } catch (Exception ex) {
        result.put("sentinelError", ex.getMessage());
      } finally {
        sentinelClient.shutdown();
      }
    }

    // 2. Verify the connection Spring Data Redis actually uses right now
    boolean connectionActive;
    try (RedisConnection conn = connectionFactory.getConnection()) {
      Object roleInfo = conn.execute("ROLE");
      connectionActive = true;
      result.put("connectionActive", true);
      result.put("roleResponse", decodeRedisValue(roleInfo));
    } catch (Exception ex) {
      connectionActive = false;
      result.put("connectionActive", false);
      result.put("connectionError", ex.getMessage());
    }

    if (!connectionActive) {
      result.put("status", "ERROR");
      result.put("error", "Redis primary and replica are unavailable");
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(result);
    }

    result.put("status", "UP");
    return ResponseEntity.ok(result);
  }

  private Object decodeRedisValue(Object value) {
    if (value instanceof byte[] bytes) {
      return new String(bytes, StandardCharsets.UTF_8);
    }
    if (value instanceof List<?> list) {
      List<Object> decoded = new ArrayList<>(list.size());
      for (Object item : list) {
        decoded.add(decodeRedisValue(item));
      }
      return decoded;
    }
    return value;
  }
}
