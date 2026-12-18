package com.hmdp.config;

import com.hmdp.utils.RedisConstants;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedissonConfig {

    @Value("${spring.redis.host:127.0.0.1}")
    private String redisHost;

    @Value("${spring.redis.port:6379}")
    private int redisPort;

    @Bean
    public RedissonClient redissonClient(){
        //配置：复用 Spring Redis 配置，支持容器部署时通过 REDIS_HOST/REDIS_PORT 指向 redis 服务
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + redisHost + ":" + redisPort)
                .setConnectionPoolSize(4)
                .setConnectionMinimumIdleSize(1);
        // 使用 Netty 的堆内存分配，避免直接内存不足
        config.setNettyThreads(2);
        return Redisson.create(config);
    }
}
