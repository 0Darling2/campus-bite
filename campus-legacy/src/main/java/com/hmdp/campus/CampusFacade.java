package com.hmdp.campus;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.campus.dto.CampusMealVO;
import com.hmdp.campus.dto.CampusStallVO;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.entity.ShopType;
import com.hmdp.entity.Voucher;
import com.hmdp.service.IBlogService;
import com.hmdp.service.IShopService;
import com.hmdp.service.IShopTypeService;
import com.hmdp.service.IVoucherService;
import com.hmdp.utils.SystemConstants;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 校园点餐领域门面：把底层「商铺/优惠券/博客」翻译为「档口/套餐/探店评价」。
 * 只做语义转换，全部业务能力复用原有 Service，原有代码零改动。
 */
@Component
public class CampusFacade {

    @Resource private IShopService shopService;
    @Resource private IShopTypeService shopTypeService;
    @Resource private IVoucherService voucherService;
    @Resource private IBlogService blogService;

    /** 档口详情（走逻辑过期缓存；缓存未预热时回源 DB 兜底，保证演示环境可用） */
    public Result getStall(Long stallId) throws InterruptedException {
        Result result = shopService.queryById(stallId);
        if (Boolean.TRUE.equals(result.getSuccess()) && result.getData() != null) {
            return Result.ok(toStallVO((Shop) result.getData()));
        }
        // 逻辑过期缓存依赖预热，演示环境可能未预热 → 回源兜底
        Shop shop = shopService.getById(stallId);
        if (shop == null) {
            return Result.fail("档口不存在");
        }
        return Result.ok(toStallVO(shop));
    }

    /** 按档口分类分页；带 x/y 时走 GEO 附近档口 */
    public Result listStalls(Integer categoryId, Integer current, Double x, Double y) {
        Result result = shopService.queryShopByType(categoryId, current, x, y);
        if (!Boolean.TRUE.equals(result.getSuccess()) || result.getData() == null) {
            return result;
        }
        Object data = result.getData();
        List<Shop> shops = data instanceof List ? (List<Shop>) data : Collections.emptyList();
        List<CampusStallVO> vos = shops.stream().map(this::toStallVO).collect(Collectors.toList());
        return Result.ok(vos, result.getTotal());
    }

    /** 按档口名搜索 */
    public Result searchStalls(String keyword, Integer current) {
        Page<Shop> page = shopService.query()
                .like(StrUtil.isNotBlank(keyword), "name", keyword)
                .page(new Page<>(current == null ? 1 : current, SystemConstants.MAX_PAGE_SIZE));
        return Result.ok(page.getRecords().stream().map(this::toStallVO).collect(Collectors.toList()), page.getTotal());
    }

    /** 查询某档口的套餐列表（含秒杀库存） */
    public Result listMeals(Long stallId) {
        Result result = voucherService.queryVoucherOfShop(stallId);
        if (!Boolean.TRUE.equals(result.getSuccess()) || result.getData() == null) {
            return result;
        }
        List<Voucher> vouchers = (List<Voucher>) result.getData();
        return Result.ok(vouchers.stream().map(this::toMealVO).collect(Collectors.toList()));
    }

    /** 热门探店评价 */
    public Result hotReviews(Integer current) {
        return blogService.queryHotBlog(current == null ? 1 : current);
    }

    /** 档口分类列表 */
    public Result categories() {
        return shopTypeService.querySort();
    }

    private CampusStallVO toStallVO(Shop shop) {
        CampusStallVO vo = new CampusStallVO();
        vo.setStallId(shop.getId());
        vo.setStallName(shop.getName());
        vo.setCategoryId(shop.getTypeId());
        ShopType type = shopTypeService.getById(shop.getTypeId());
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
        return Arrays.stream(images.split(","))
                .map(String::trim)
                .filter(StrUtil::isNotBlank)
                .collect(Collectors.toList());
    }
}
