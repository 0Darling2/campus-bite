package com.hmdp.seckill.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动预热任务：应用启动完成后调用 SeckillService.preheat() 把秒杀库存写入 Redis。
 * 用 ApplicationRunner 而不是 @PostConstruct，确保此时 RestTemplate / Redis 连接池等依赖已就绪。
 */
@Component
public class SeckillPreheatRunner implements ApplicationRunner {

    private final SeckillService seckillService;

    public SeckillPreheatRunner(SeckillService seckillService) {
        this.seckillService = seckillService;
    }

    @Override
    public void run(ApplicationArguments args) {
        seckillService.preheat();
    }
}
