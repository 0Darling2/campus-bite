package com.hmdp.catalog.controller;

import com.hmdp.catalog.dto.DishDetailVO;
import com.hmdp.catalog.entity.Dish;
import com.hmdp.catalog.service.CampusFacade;
import com.hmdp.catalog.service.DishService;
import com.hmdp.catalog.service.ShopService;
import com.hmdp.catalog.service.ShopTypeService;
import com.hmdp.common.api.Result;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 学生侧公共只读接口（/campus/**）。
 * <p>
 * 这些接口在网关匿名白名单内（GET 且非 /campus/orders/**），所以 RoleAuthInterceptor 会把
 * 租户上下文设为 PUBLIC_READONLY（允许跨档口读菜品）。
 * 注意：仍要求请求带有网关的 X-Gateway-Token，直接访问 catalog-service 端口会被 401 拒绝。
 */
@RestController
@RequestMapping("/campus")
public class CampusController {

    private final CampusFacade campusFacade;
    private final DishService dishService;
    private final ShopService shopService;
    private final ShopTypeService shopTypeService;

    public CampusController(CampusFacade campusFacade, DishService dishService,
                            ShopService shopService, ShopTypeService shopTypeService) {
        this.campusFacade = campusFacade;
        this.dishService = dishService;
        this.shopService = shopService;
        this.shopTypeService = shopTypeService;
    }

    /** 档口分类列表（/campus/categories） */
    @GetMapping("/categories")
    public Result<?> categories() {
        return campusFacade.categories();
    }

    /** 档口列表：按分类分页，可选 x/y 走附近档口 GEO 查询 */
    @GetMapping("/stalls")
    public Result<?> stalls(
            @RequestParam(value = "categoryId", defaultValue = "1") Integer categoryId,
            @RequestParam(value = "current", defaultValue = "1") Integer current,
            @RequestParam(value = "x", required = false) Double x,
            @RequestParam(value = "y", required = false) Double y) {
        return campusFacade.listStalls(categoryId, current, x, y);
    }

    /** 按关键词搜索档口 */
    @GetMapping("/stalls/search")
    public Result<?> search(@RequestParam(value = "keyword", required = false) String keyword,
                            @RequestParam(value = "current", defaultValue = "1") Integer current) {
        return campusFacade.searchStalls(keyword, current);
    }

    /** 档口详情（/campus/stall/1） */
    @GetMapping("/stall/{stallId}")
    public Result<?> stall(@PathVariable("stallId") Long stallId) {
        return campusFacade.getStall(stallId);
    }

    /** 某档口的套餐列表（含秒杀库存/时间窗） */
    @GetMapping("/stall/{stallId}/meals")
    public Result<?> meals(@PathVariable("stallId") Long stallId) {
        return campusFacade.listMeals(stallId);
    }

    /**
     * 某档口的普通点餐菜品（只返回在售 status=1，分页）。
     * 属于 D2 新增的 P2 接口；查询条件显式带 shop_id + status，不依赖租户插件。
     */
    @GetMapping("/stall/{stallId}/dishes")
    public Result<?> stallDishes(@PathVariable("stallId") Long stallId,
                                 @RequestParam(value = "current", defaultValue = "1") Integer current,
                                 @RequestParam(value = "size", defaultValue = "10") Integer size) {
        return Result.ok(dishService.pageStallDishes(stallId, current, size));
    }

    /**
     * 学生侧菜品详情（走 cache:dish:{id} 缓存）。
     * 返回 DishDetailVO（dishId/stallId 语义字段），下架菜品对学生的表现与不存在一致。
     */
    @GetMapping("/dish/{dishId}")
    public Result<DishDetailVO> dishDetail(@PathVariable("dishId") Long dishId) {
        Dish dish = dishService.getDetailForStudent(dishId);
        if (dish == null || dish.getStatus() == null || dish.getStatus() != 1) {
            return Result.fail("菜品不存在或已下架");
        }
        return Result.ok(DishDetailVO.from(dish));
    }

    /** 热门探店评价（作者信息通过 user-service 内部接口补齐） */
    @GetMapping("/reviews/hot")
    public Result<?> hotReviews(@RequestParam(value = "current", defaultValue = "1") Integer current) {
        return campusFacade.hotReviews(current);
    }

    /**
     * 档口分类字典（辅助接口）：给前端在一个请求里同时拿到分类名。
     * 该路径同样在 /campus/** 匿名白名单内。
     */
    @GetMapping("/categories/dict")
    public Result<?> categoryDict() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("categories", shopTypeService.listAllSorted());
        return Result.ok(data);
    }
}
