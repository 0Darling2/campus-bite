package com.hmdp.catalog.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.catalog.dto.CampusMealVO;
import com.hmdp.catalog.dto.CampusStallVO;
import com.hmdp.catalog.entity.Shop;
import com.hmdp.catalog.entity.ShopType;
import com.hmdp.catalog.entity.Voucher;
import com.hmdp.common.api.Result;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 校园点餐领域门面：把底层实体（Shop/Voucher/Blog）翻译为校园语义（档口/套餐/探店评价）的 VO。
 * 只做字段转换与组合，不直接访问数据库。
 */
@Component
public class CampusFacade {

    private final ShopService shopService;
    private final ShopTypeService shopTypeService;
    private final VoucherService voucherService;
    private final BlogService blogService;

    public CampusFacade(ShopService shopService, ShopTypeService shopTypeService,
                        VoucherService voucherService, BlogService blogService) {
        this.shopService = shopService;
        this.shopTypeService = shopTypeService;
        this.voucherService = voucherService;
        this.blogService = blogService;
    }

    /** 档口详情：先查逻辑过期缓存；演示环境未预热时回源 DB 兜底。 */
    public Result<CampusStallVO> getStall(Long stallId) {
        Result<Shop> result = shopService.queryById(stallId);
        if (Boolean.TRUE.equals(result.getSuccess()) && result.getData() != null) {
            return Result.ok(toStallVO(result.getData()));
        }
        Shop shop = shopService.getById(stallId);
        if (shop == null) {
            return Result.fail("档口不存在");
        }
        return Result.ok(toStallVO(shop));
    }

    /** 按分类分页查档口；带 x/y 时走 GEO 附近查询。 */
    public Result<List<CampusStallVO>> listStalls(Integer categoryId, Integer current, Double x, Double y) {
        Result<List<Shop>> result = shopService.queryShopByType(categoryId, current, x, y);
        if (!Boolean.TRUE.equals(result.getSuccess()) || result.getData() == null) {
            return Result.fail(result.getErrorMsg());
        }
        List<CampusStallVO> vos = new ArrayList<>();
        for (Shop shop : result.getData()) {
            vos.add(toStallVO(shop));
        }
        return Result.ok(vos, result.getTotal());
    }

    /** 按名称搜索档口。 */
    public Result<List<CampusStallVO>> searchStalls(String keyword, Integer current) {
        Page<Shop> page = shopService.search(keyword, current);
        List<CampusStallVO> vos = new ArrayList<>();
        for (Shop shop : page.getRecords()) {
            vos.add(toStallVO(shop));
        }
        return Result.ok(vos, page.getTotal());
    }

    /** 某档口的套餐列表（含秒杀库存）。 */
    public Result<List<CampusMealVO>> listMeals(Long stallId) {
        Result<List<Voucher>> result = voucherService.queryVoucherOfShop(stallId);
        if (!Boolean.TRUE.equals(result.getSuccess()) || result.getData() == null) {
            return Result.fail(result.getErrorMsg());
        }
        List<CampusMealVO> vos = new ArrayList<>();
        for (Voucher voucher : result.getData()) {
            vos.add(toMealVO(voucher));
        }
        return Result.ok(vos);
    }

    /** 热门探店评价。 */
    public Result<?> hotReviews(Integer current) {
        return blogService.queryHotBlog(current);
    }

    /** 档口分类列表。 */
    public Result<?> categories() {
        return shopTypeService.querySort();
    }

    private CampusStallVO toStallVO(Shop shop) {
        CampusStallVO vo = new CampusStallVO();
        vo.setStallId(shop.getId());
        vo.setStallName(shop.getName());
        vo.setCategoryId(shop.getTypeId());
        ShopType type = shop.getTypeId() == null ? null : shopTypeService.getById(shop.getTypeId());
        vo.setCategoryName(type == null ? "其他" : type.getName());
        vo.setImages(splitImages(shop.getImages()));
        vo.setCafeteria(shop.getArea());
        vo.setWindowNo(shop.getAddress());
        vo.setAvgPrice(shop.getAvgPrice());
        vo.setSold(shop.getSold());
        vo.setCommentCount(shop.getComments());
        vo.setScore(shop.getScore() == null ? null : shop.getScore() / 10.0);
        vo.setOpenHours(shop.getOpenHours());
        vo.setDistance(shop.getDistance());
        return vo;
    }

    private CampusMealVO toMealVO(Voucher v) {
        CampusMealVO vo = new CampusMealVO();
        vo.setMealId(v.getId());
        vo.setStallId(v.getShopId());
        vo.setMealName(v.getTitle());
        vo.setSubtitle(v.getSubTitle());
        vo.setRules(v.getRules());
        vo.setPayValue(v.getPayValue());
        vo.setActualValue(v.getActualValue());
        vo.setType(v.getType());
        vo.setStock(v.getStock());
        vo.setBeginTime(v.getBeginTime());
        vo.setEndTime(v.getEndTime());
        return vo;
    }

    private List<String> splitImages(String images) {
        if (StrUtil.isBlank(images)) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (String part : Arrays.asList(images.split(","))) {
            String s = part.trim();
            if (!s.isEmpty()) {
                result.add(s);
            }
        }
        return result;
    }
}
