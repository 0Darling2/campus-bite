package com.hmdp.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.config.TenantContext;
import com.hmdp.dto.Result;
import com.hmdp.entity.Dish;
import com.hmdp.service.IDishService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * 商家菜品管理。所有接口都不接收 shopId：
 * 查询/更新由 TenantLineInnerInterceptor 自动追加 shop_id 条件，新增时从 TenantContext 注入。
 */
@RestController
@RequestMapping("/merchant/dishes")
public class MerchantDishController {

    @Resource
    private IDishService dishService;

    @GetMapping
    public Result list(@RequestParam(defaultValue = "1") Integer current,
                       @RequestParam(defaultValue = "10") Integer size) {
        // 使用字符串列名而非 Lambda：兼容 JDK 17 运行时（MyBatis-Plus 3.4.x Lambda 元数据反射需要 --add-opens）
        Page<Dish> page = dishService.page(new Page<>(current, size),
                new QueryWrapper<Dish>().orderByAsc("id"));
        return Result.ok(page);
    }

    @GetMapping("/{id}")
    public Result get(@PathVariable Long id) {
        Dish dish = dishService.getById(id);
        return dish == null ? Result.fail("菜品不存在或不属于当前档口") : Result.ok(dish);
    }

    @PostMapping
    public Result save(@RequestBody Dish dish) {
        if (dish.getName() == null || dish.getName().trim().isEmpty() || dish.getPrice() == null) {
            return Result.fail("菜名和价格不能为空");
        }
        dish.setId(null);
        dish.setShopId(TenantContext.getShopId());
        dishService.save(dish);
        return Result.ok(dish.getId());
    }

    @PutMapping("/{id}")
    public Result update(@PathVariable Long id, @RequestBody Dish dish) {
        dish.setId(id);
        dish.setShopId(TenantContext.getShopId());
        boolean ok = dishService.updateById(dish);
        return ok ? Result.ok() : Result.fail("菜品不存在或无权修改");
    }

    @DeleteMapping("/{id}")
    public Result remove(@PathVariable Long id) {
        boolean ok = dishService.removeById(id);
        return ok ? Result.ok() : Result.fail("菜品不存在或无权删除");
    }
}
