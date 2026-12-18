package com.hmdp.controller;

import com.hmdp.campus.CampusFacade;
import com.hmdp.dto.Result;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * 校园点餐平台 · 对外领域 API
 * 路径与字段全部使用「档口 / 套餐 / 探店」语义，底层复用点评原服务。
 */
@RestController
@RequestMapping("/campus")
public class CampusController {

    @Resource
    private CampusFacade campusFacade;

    /** 档口详情：/campus/stall/1 */
    @GetMapping("/stall/{stallId}")
    public Result stall(@PathVariable Long stallId) throws InterruptedException {
        return campusFacade.getStall(stallId);
    }

    /** 档口列表：/campus/stalls?categoryId=1&current=1 */
    @GetMapping("/stalls")
    public Result stalls(
            @RequestParam(value = "categoryId", defaultValue = "1") Integer categoryId,
            @RequestParam(value = "current", defaultValue = "1") Integer current,
            @RequestParam(value = "x", required = false) Double x,
            @RequestParam(value = "y", required = false) Double y) {
        return campusFacade.listStalls(categoryId, current, x, y);
    }

    /** 搜索档口：/campus/stalls/search?keyword=牛肉面 */
    @GetMapping("/stalls/search")
    public Result search(@RequestParam(value = "keyword", required = false) String keyword,
                         @RequestParam(value = "current", defaultValue = "1") Integer current) {
        return campusFacade.searchStalls(keyword, current);
    }

    /** 档口分类列表 */
    @GetMapping("/categories")
    public Result categories() {
        return campusFacade.categories();
    }

    /** 某档口的套餐列表 */
    @GetMapping("/stall/{stallId}/meals")
    public Result meals(@PathVariable Long stallId) {
        return campusFacade.listMeals(stallId);
    }

    /** 热门探店评价 */
    @GetMapping("/reviews/hot")
    public Result hotReviews(@RequestParam(value = "current", defaultValue = "1") Integer current) {
        return campusFacade.hotReviews(current);
    }
}
