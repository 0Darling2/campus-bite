package com.hmdp.catalog.controller;

import com.hmdp.catalog.entity.Dish;
import com.hmdp.catalog.service.DishService;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import org.springframework.web.bind.annotation.*;

/**
 * 商家菜品管理（/merchant/dishes/**）。
 * <p>
 * 接口设计的关键点：所有接口都不接收 shopId 参数。
 * - 查询/更新/删除：由 MyBatis-Plus 租户插件自动追加 shop_id = 当前商家；
 * - 新增：从 TenantContext（由网关身份 + RoleAuthInterceptor 注入）取 shopId 强制写入，
 *   即使请求体里带了 shopId=2 也会被覆盖。
 * 访问前提：网关预检 role=1 且 shopId 非空，服务端 RoleAuthInterceptor 再校验一次。
 */
@RestController
@RequestMapping("/merchant/dishes")
@RequireRole(1)
public class MerchantDishController {

    private final DishService dishService;

    public MerchantDishController(DishService dishService) {
        this.dishService = dishService;
    }

    /** 本档口菜品分页列表（租户插件自动过滤其他档口） */
    @GetMapping
    public Result<?> list(@RequestParam(value = "current", defaultValue = "1") Integer current,
                          @RequestParam(value = "size", defaultValue = "10") Integer size) {
        return Result.ok(dishService.pageMerchant(current, size));
    }

    /** 查看单个菜品：不属于当前档口时返回 null → 统一失败话术，不暴露存在性 */
    @GetMapping("/{id}")
    public Result<Dish> get(@PathVariable("id") Long id) {
        Dish dish = dishService.getForMerchant(id);
        return dish == null ? Result.fail("菜品不存在或不属于当前档口") : Result.ok(dish);
    }

    /** 新增菜品：忽略 body.shopId，强制落到当前商家档口；成功后缓存由写路径负责失效 */
    @PostMapping
    public Result<Long> save(@RequestBody Dish dish) {
        String error = dishService.validate(dish);
        if (error != null) {
            return Result.fail(error);
        }
        return Result.ok(dishService.create(dish));
    }

    /** 修改菜品（改价/上下架等）：别家菜品影响行数为 0 → 返回失败；成功后同步删缓存 + 500ms 延迟双删 */
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody Dish dish) {
        boolean ok = dishService.update(id, dish);
        return ok ? Result.ok() : Result.fail("菜品不存在或无权修改");
    }

    /** 删除菜品：别家菜品影响行数为 0 → 返回失败；成功后删缓存 */
    @DeleteMapping("/{id}")
    public Result<Void> remove(@PathVariable("id") Long id) {
        boolean ok = dishService.delete(id);
        return ok ? Result.ok() : Result.fail("菜品不存在或无权删除");
    }
}
