package com.hmdp.catalog.controller;

import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理员查看目录主数据（/admin/dishes、/admin/categories）。
 * <p>
 * 权限：@RequireRole(2) + /admin/** 路径兜底，租户上下文为 PLATFORM（可看全平台数据）。
 * 数据范围：只查 campus_catalog schema 内的 tb_dish / tb_shop / tb_shop_type，不碰用户/订单表。
 * 绑定商家等身份操作在 user-service 的 /admin/merchants/**。
 */
@RestController
@RequestMapping("/admin")
@RequireRole(2)
public class AdminCatalogController {

    private final JdbcTemplate jdbcTemplate;

    public AdminCatalogController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 合规查看：全平台菜品（带 shop_id 与档口名），便于审计租户归属 */
    @GetMapping("/dishes")
    public Result<List<Map<String, Object>>> dishes() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT d.id, d.shop_id, s.name AS stall_name, d.name, d.price, d.status " +
                        "FROM tb_dish d JOIN tb_shop s ON s.id = d.shop_id " +
                        "ORDER BY d.shop_id, d.id LIMIT 200");
        return Result.ok(rows);
    }

    /** 分类字典（管理员视角） */
    @GetMapping("/categories")
    public Result<List<Map<String, Object>>> categories() {
        return Result.ok(jdbcTemplate.queryForList("SELECT id, name FROM tb_shop_type ORDER BY id"));
    }
}
