package com.hmdp.admin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 管理端 BFF 服务（Phase D5，:8085）：
 * <ul>
 *   <li>只做聚合/展示编排：/admin/overview 并行调用 user/catalog/order 内部统计接口；</li>
 *   <li>不拥有核心业务表、不连任何业务数据库（无 DataSource/MyBatis 依赖）；</li>
 *   <li>scanBasePackages 同时扫描 com.hmdp.common.web，让公共的全局异常处理/拦截器/RequestIdFilter 参与装配。</li>
 * </ul>
 */
@SpringBootApplication(scanBasePackages = {"com.hmdp.admin", "com.hmdp.common.web"})
public class AdminServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminServiceApplication.class, args);
    }
}
