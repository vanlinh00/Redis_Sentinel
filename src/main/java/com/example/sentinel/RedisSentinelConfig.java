package com.example.sentinel;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.ReadFrom;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.resource.DnsResolvers;
import io.lettuce.core.resource.SocketAddressResolver;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.data.redis.ClientResourcesBuilderCustomizer;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedisSentinelConfig {

  private static final Set<String> DOCKER_HOST_ALIASES = Set.of(
      "172.28.0.10",
      "172.28.0.11",
      "172.28.0.21",
      "172.28.0.22",
      "172.28.0.23",
      "redis-master",
      "redis-replica",
      "sentinel-1",
      "sentinel-2",
      "sentinel-3"
  );

  @Bean
  public ClientResourcesBuilderCustomizer clientResourcesBuilderCustomizer(
      @Value("${spring.data.redis.sentinel.nodes:127.0.0.1:26379}") String sentinelNodes) {

    boolean runningOnLocalHost = sentinelNodes.contains("127.0.0.1") || sentinelNodes.contains("localhost");

    SocketAddressResolver resolver = new SocketAddressResolver(DnsResolvers.JVM_DEFAULT) {
      @Override
      public SocketAddress resolve(RedisURI redisURI) {
        String host = redisURI.getHost();
        if (runningOnLocalHost && host != null && DOCKER_HOST_ALIASES.contains(host)) {
          return new InetSocketAddress("127.0.0.1", redisURI.getPort());
        }
        return super.resolve(redisURI);
      }
    };

    return builder -> builder.socketAddressResolver(resolver);
  }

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
