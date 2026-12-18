package com.hmdp.controller;

import com.hmdp.dto.Result;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.List;
import java.util.Map;

/**
 * 平台管理员：管主数据、商家准入与合规，不管商家日常经营（改价/上下架由商家自己做）。
 * 管理员请求不设置 TenantContext，租户插件跳过，可查看全平台数据。
 */
@RestController
@RequestMapping("/admin")
public class AdminController {

    @Resource
    private JdbcTemplate jdbcTemplate;

    /** 全平台数据看板 */
    @GetMapping("/overview")
    public Result overview() {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("students", jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tb_user WHERE role=0", Long.class));
        data.put("merchants", jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tb_user WHERE role=1", Long.class));
        data.put("stalls", jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tb_shop", Long.class));
        data.put("dishes", jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tb_dish", Long.class));
        data.put("orders", jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tb_voucher_order", Long.class));
        return Result.ok(data);
    }

    /** 商家账号与档口绑定关系 */
    @GetMapping("/merchants")
    public Result merchants() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT u.id, u.phone, u.nick_name, u.shop_id, s.name AS stall_name " +
                "FROM tb_user u LEFT JOIN tb_shop s ON s.id=u.shop_id " +
                "WHERE u.role=1 ORDER BY u.shop_id");
        return Result.ok(rows);
    }

    /** 商家入驻：由管理员分配租户（shop_id），这是数据隔离的根 */
    @PostMapping("/merchants/bind")
    public Result bindMerchant(@RequestBody Map<String, Object> body) {
        Object phoneObj = body.get("phone");
        Object shopObj = body.get("shopId");
        if (phoneObj == null || shopObj == null) {
            return Result.fail("缺少 phone 或 shopId");
        }
        long shopId;
        try {
            shopId = Long.parseLong(shopObj.toString());
        } catch (NumberFormatException e) {
            return Result.fail("shopId 非法");
        }
        Long exists = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tb_shop WHERE id=?", Long.class, shopId);
        if (exists == null || exists == 0) {
            return Result.fail("档口不存在");
        }
        int updated = jdbcTemplate.update(
                "UPDATE tb_user SET role=1, shop_id=? WHERE phone=? AND role<>2", shopId, phoneObj.toString());
        if (updated != 1) {
            return Result.fail("账号不存在或为管理员账号");
        }
        return Result.ok();
    }

    /** 分类与标签字典 */
    @GetMapping("/categories")
    public Result categories() {
        return Result.ok(jdbcTemplate.queryForList("SELECT id, name FROM tb_shop_type ORDER BY id"));
    }

    /** 合规查看：全平台菜品（含租户标识，便于审计） */
    @GetMapping("/dishes")
    public Result dishes() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT d.id, d.shop_id, s.name AS stall_name, d.name, d.price, d.status " +
                "FROM tb_dish d JOIN tb_shop s ON s.id=d.shop_id ORDER BY d.shop_id, d.id LIMIT 200");
        return Result.ok(rows);
    }
}
