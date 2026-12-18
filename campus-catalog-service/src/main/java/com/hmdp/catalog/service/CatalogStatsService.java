package com.hmdp.catalog.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.catalog.entity.Dish;
import com.hmdp.catalog.mapper.DishMapper;
import com.hmdp.catalog.mapper.SeckillVoucherMapper;
import com.hmdp.catalog.mapper.ShopMapper;
import com.hmdp.catalog.mapper.VoucherMapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * D5 目录域统计（供 admin-service BFF 聚合看板）。
 * 数据属主是 catalog-service：BFF 只通过内部接口拿聚合数字，不直连 campus_catalog。
 * tb_dish 是租户表，必须在 PLATFORM 上下文下统计全平台数量，符合租户插件 fail-closed 约定。
 */
@Service
public class CatalogStatsService {

    private final ShopMapper shopMapper;
    private final DishMapper dishMapper;
    private final VoucherMapper voucherMapper;
    private final SeckillVoucherMapper seckillVoucherMapper;

    public CatalogStatsService(ShopMapper shopMapper, DishMapper dishMapper,
                               VoucherMapper voucherMapper, SeckillVoucherMapper seckillVoucherMapper) {
        this.shopMapper = shopMapper;
        this.dishMapper = dishMapper;
        this.voucherMapper = voucherMapper;
        this.seckillVoucherMapper = seckillVoucherMapper;
    }

    /** 聚合档口/菜品/套餐/秒杀活动数量；只返回计数，不返回明细。 */
    public Result<Map<String, Object>> stats() {
        return TenantContext.runAsPlatform(() -> {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stalls", countShop());
            long dishes = countLong(dishMapper.selectCount(new QueryWrapper<Dish>()));
            long onSaleDishes = countLong(dishMapper.selectCount(new QueryWrapper<Dish>().eq("status", 1)));
            data.put("dishes", dishes);
            data.put("onSaleDishes", onSaleDishes);
            data.put("vouchers", countLong(voucherMapper.selectCount(new QueryWrapper<>())));
            data.put("seckillVouchers", countLong(seckillVoucherMapper.selectCount(new QueryWrapper<>())));
            return Result.ok(data);
        });
    }

    private long countShop() {
        return countLong(shopMapper.selectCount(new QueryWrapper<>()));
    }

    private long countLong(Integer value) {
        return value == null ? 0L : value.longValue();
    }
}
