package com.hmdp.catalog;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 目录域服务启动类（端口 8082，schema campus_catalog）。
 * 负责：档口/分类/菜品/套餐/评价的读接口，商家菜品 CRUD（租户隔离），管理员菜品/分类审计，
 * 以及菜品详情缓存 cache:dish:{id}。
 */
@SpringBootApplication(scanBasePackages = {"com.hmdp.catalog", "com.hmdp.common.web"})
@MapperScan("com.hmdp.catalog.mapper")
public class CatalogServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CatalogServiceApplication.class, args);
    }
}
