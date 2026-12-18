package com.hmdp.user;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 用户域服务启动类（端口 8081，schema campus_user）。
 * <p>
 * scanBasePackages 同时扫描 com.hmdp.common.web，让公共的全局异常处理/拦截器类可以参与装配；
 * @MapperScan 只扫描本服务的 mapper 包，绝不能扫描其他服务的 mapper（每个服务只碰自己的库）。
 */
@SpringBootApplication(scanBasePackages = {"com.hmdp.user", "com.hmdp.common.web"})
@MapperScan("com.hmdp.user.mapper")
public class UserServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(UserServiceApplication.class, args);
    }
}
