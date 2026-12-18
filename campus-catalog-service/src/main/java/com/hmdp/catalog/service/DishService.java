package com.hmdp.catalog.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.catalog.entity.Dish;
import com.hmdp.catalog.mapper.DishMapper;
import com.hmdp.common.tenant.TenantContext;
import com.hmdp.common.tenant.TenantContextMissingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 菜品业务：商家 CRUD（租户隔离）+ 学生侧只读 + 详情缓存。
 * <p>
 * 注意：所有 mapper 调用都会经过 MyBatis-Plus 租户插件：
 * <ul>
 *   <li>/merchant/dishes/** 请求在 MERCHANT 模式 → 插件自动给 tb_dish 的查询/更新/删除追加 shop_id = 当前商家；</li>
 *   <li>/campus/** 请求在 PUBLIC_READONLY 模式 → 插件跳过租户过滤，我们自己在 SQL 里显式带 shop_id/status 条件。</li>
 * </ul>
 */
@Slf4j
@Service
public class DishService {

    private final DishMapper dishMapper;
    private final DishCacheService dishCacheService;

    public DishService(DishMapper dishMapper, DishCacheService dishCacheService) {
        this.dishMapper = dishMapper;
        this.dishCacheService = dishCacheService;
    }

    /** 商家菜品分页：靠租户插件自动只看自己档口。用字符串列名而非 Lambda，兼容 JDK 8/17。 */
    public Page<Dish> pageMerchant(Integer current, Integer size) {
        return dishMapper.selectPage(new Page<>(pageNo(current), pageSize(size)),
                new QueryWrapper<Dish>().orderByAsc("id"));
    }

    /** 商家查看单个菜品：非本档口时租户插件让查询返回 null。 */
    public Dish getForMerchant(Long id) {
        return dishMapper.selectById(id);
    }

    /**
     * 商家新增菜品：忽略请求体里的 shopId，强制写成当前商家上下文中的 shopId。
     * TenantContext 不是 MERCHANT（shopId 为空）时抛异常，属于编程错误/越权尝试，fail-closed。
     */
    @Transactional
    public Long create(Dish dish) {
        Long shopId = TenantContext.getShopId();
        if (shopId == null) {
            throw new TenantContextMissingException("新增菜品缺少商家租户上下文");
        }
        dish.setId(null);
        dish.setShopId(shopId);
        // 填默认值，避免前端没传导致数据库 NOT NULL 报错
        if (dish.getStatus() == null) {
            dish.setStatus(1);
        }
        if (dish.getStock() == null) {
            dish.setStock(999);
        }
        dishMapper.insert(dish);
        return dish.getId();
    }

    /**
     * 商家修改菜品：updateById 会被租户插件追加 shop_id 条件，
     * 试图改别家菜品时影响行数为 0，返回 false（不泄露该菜品是否存在）。
     */
    @Transactional
    public boolean update(Long id, Dish dish) {
        Long shopId = TenantContext.getShopId();
        if (shopId == null) {
            throw new TenantContextMissingException("修改菜品缺少商家租户上下文");
        }
        dish.setId(id);
        // 不允许通过请求体把菜品改到别的档口
        dish.setShopId(shopId);
        int rows = dishMapper.updateById(dish);
        boolean ok = rows > 0;
        if (ok) {
            // 先更新 DB，事务提交后再删缓存（同步删 + 500ms 延迟双删）
            dishCacheService.evictAfterCommit(id);
        }
        return ok;
    }

    /** 商家删除菜品：同样受租户插件保护；删除成功后删缓存。 */
    @Transactional
    public boolean delete(Long id) {
        Long shopId = TenantContext.getShopId();
        if (shopId == null) {
            throw new TenantContextMissingException("删除菜品缺少商家租户上下文");
        }
        int rows = dishMapper.deleteById(id);
        boolean ok = rows > 0;
        if (ok) {
            dishCacheService.evictAfterCommit(id);
        }
        return ok;
    }

    /**
     * 学生侧菜品详情（带缓存）：Cache Aside 流程。
     * 返回 null 表示菜品不存在（或已下架，由调用方决定如何提示）。
     */
    public Dish getDetailForStudent(Long dishId) {
        DishCacheService.Lookup lookup = dishCacheService.get(dishId);
        if (lookup.isHit()) {
            Dish cached = lookup.getValue();
            log.debug("菜品详情缓存命中 dishId={} hitValue={}", dishId, cached != null);
            return cached;
        }
        // 未命中：回源 DB
        Dish dish = dishMapper.selectById(dishId);
        dishCacheService.put(dishId, dish);
        return dish;
    }

    /** 某档口在售菜品分页（学生只看 status=1）。 */
    public Page<Dish> pageStallDishes(Long stallId, Integer current, Integer size) {
        QueryWrapper<Dish> wrapper = new QueryWrapper<Dish>()
                .eq("shop_id", stallId)
                .eq("status", 1)
                .orderByAsc("id");
        return dishMapper.selectPage(new Page<>(pageNo(current), pageSize(size)), wrapper);
    }

    private int pageNo(Integer current) {
        return current == null || current < 1 ? 1 : current;
    }

    private int pageSize(Integer size) {
        if (size == null || size < 1) {
            return 10;
        }
        return Math.min(size, 100);
    }

    /** 校验新增/修改菜品的基本字段（保持旧接口 200 + fail 的兼容语义）。 */
    public String validate(Dish dish) {
        if (dish == null || StrUtil.isBlank(dish.getName()) || dish.getPrice() == null) {
            return "菜名和价格不能为空";
        }
        return null;
    }
}
