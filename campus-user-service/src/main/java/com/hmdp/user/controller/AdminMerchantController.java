package com.hmdp.user.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.user.client.CatalogClient;
import com.hmdp.user.entity.User;
import com.hmdp.user.mapper.UserMapper;
import com.hmdp.user.service.TokenSessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员维护商家准入（/admin/merchants/**）。
 * <p>
 * 为什么在 user-service：tb_user.role/shop_id 是“谁是商家、属于哪个档口”的唯一来源，
 * 角色绑定是身份数据，归用户域所有。管理员看全平台数据，但管理员的日常经营（改菜等）不在这里。
 * 鉴权：网关 /admin/** 预检 role=2，这里 @RequireRole(2) + 路径兜底双重校验，上下文为 PLATFORM。
 */
@Slf4j
@RestController
@RequestMapping("/admin/merchants")
@RequireRole(2)
public class AdminMerchantController {

    private final UserMapper userMapper;
    private final CatalogClient catalogClient;
    private final TokenSessionService tokenSessionService;

    public AdminMerchantController(UserMapper userMapper, CatalogClient catalogClient,
                                   TokenSessionService tokenSessionService) {
        this.userMapper = userMapper;
        this.catalogClient = catalogClient;
        this.tokenSessionService = tokenSessionService;
    }

    /** 商家账号与档口绑定关系（stall_name 来自 catalog-service 内部查询，失败时降级为 null） */
    @GetMapping
    public Result<List<Map<String, Object>>> merchants() {
        List<User> users = userMapper.selectList(
                new QueryWrapper<User>().eq("role", 1).orderByAsc("shop_id"));
        List<Long> shopIds = new ArrayList<>();
        for (User u : users) {
            if (u.getShopId() != null) {
                shopIds.add(u.getShopId());
            }
        }
        Map<Long, String> names = catalogClient.shopNames(shopIds);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (User u : users) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", u.getId());
            row.put("phone", u.getPhone());
            row.put("nick_name", u.getNickName());
            row.put("shop_id", u.getShopId());
            row.put("stall_name", u.getShopId() == null ? null : names.get(u.getShopId()));
            rows.add(row);
        }
        return Result.ok(rows);
    }

    /**
     * 绑定商家：把指定手机号的非管理员账号设为 role=1 并绑定到 shopId 档口。
     * 这是数据隔离的根——没有这一步，商家账号的 shopId 为空，访问 /merchant/** 会 403。
     */
    @PostMapping("/bind")
    public Result<Void> bind(@RequestBody Map<String, Object> body) {
        Object phoneObj = body == null ? null : body.get("phone");
        Object shopObj = body == null ? null : body.get("shopId");
        if (phoneObj == null || shopObj == null) {
            return Result.fail("缺少 phone 或 shopId");
        }
        long shopId;
        try {
            shopId = Long.parseLong(shopObj.toString());
        } catch (NumberFormatException e) {
            return Result.fail("shopId 非法");
        }
        // 档口是否存在由数据属主 catalog-service 判断（内部接口，失败时抛 503）
        if (!catalogClient.shopExists(shopId)) {
            return Result.fail("档口不存在");
        }
        // 条件更新：只能绑定非管理员账号（管理员不能被“降级”成商家）
        // 用 UpdateWrapper 显式 set，保证字段更新语义清晰
        int updated = userMapper.update(null, new UpdateWrapper<User>()
                .set("role", 1)
                .set("shop_id", shopId)
                .eq("phone", phoneObj.toString())
                .ne("role", 2));
        if (updated != 1) {
            return Result.fail("账号不存在或为管理员账号");
        }
        // 同步该账号已登录的 token 快照，让网关下一次请求就按新角色/档口放行（无需等待重新登录）
        User bound = userMapper.selectOne(new QueryWrapper<User>().eq("phone", phoneObj.toString()));
        if (bound != null) {
            tokenSessionService.syncIdentity(bound.getId(), 1, shopId);
        }
        log.info("管理员绑定商家 phone={} shopId={}", phoneObj, shopId);
        return Result.ok();
    }

    /** 解绑商家：role 恢复为学生 0，shop_id 置空 */
    @PostMapping("/{userId}/unbind")
    public Result<Void> unbind(@PathVariable("userId") Long userId) {
        // 注意：MyBatis-Plus 的实体更新会忽略 null 字段，所以这里用 UpdateWrapper 显式把 shop_id 设为 NULL
        int updated = userMapper.update(null, new UpdateWrapper<User>()
                .set("role", 0)
                .set("shop_id", null)
                .eq("id", userId)
                .eq("role", 1));
        if (updated != 1) {
            return Result.fail("商家不存在或未绑定档口");
        }
        // 解绑后立刻刷新活跃 token：role 回 0、删除 shopId，网关下一请求即 403（消除离线索权窗口）
        tokenSessionService.syncIdentity(userId, 0, null);
        log.info("管理员解绑商家 userId={}", userId);
        return Result.ok();
    }
}
