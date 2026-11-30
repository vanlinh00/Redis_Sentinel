package com.example.sentinel;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.ReadFrom;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.resource.DnsResolver;
import io.lettuce.core.resource.DnsResolvers;
import io.lettuce.core.resource.SocketAddressResolver;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import org.springframework.boot.autoconfigure.data.redis.ClientResourcesBuilderCustomizer;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedisSentinelConfig {

  @Bean
  public ClientResourcesBuilderCustomizer clientResourcesBuilderCustomizer() {
    DnsResolver dockerAwareDnsResolver = host -> {
      try {
        return DnsResolvers.JVM_DEFAULT.resolve(host);
      } catch (UnknownHostException ex) {
        if ("redis-master".equals(host) || "redis-replica".equals(host)) {
          return new InetAddress[] { InetAddress.getByAddress(host, new byte[] { 127, 0, 0, 1 }) };
        }
        throw ex;
      }
    };

    return builder -> builder.socketAddressResolver(SocketAddressResolver.create(dockerAwareDnsResolver));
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
