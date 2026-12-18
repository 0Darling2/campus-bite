package com.hmdp.catalog.controller;

import com.hmdp.catalog.entity.SeckillVoucher;
import com.hmdp.catalog.mapper.SeckillVoucherMapper;
import com.hmdp.catalog.service.CampusFacade;
import com.hmdp.catalog.service.RedisConstants;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * AI 助手只读语义工具（/api/agent/tools/** 中与目录域相关的部分）。
 * <p>
 * D2 只迁移只读工具：查档口、搜档口、按分类查、查套餐、秒杀预览。
 * 写工具（申请审批/执行秒杀）以及签到查询仍留在 legacy，D6 再统一下线或迁移。
 * 鉴权：@RequireRole（空值 = 仅需登录，角色不限），身份只来自网关注入的 UserHolder。
 */
@RestController
@RequestMapping("/api/agent/tools")
@RequireRole
public class AgentToolController {

    private final CampusFacade campusFacade;
    private final SeckillVoucherMapper seckillVoucherMapper;
    private final StringRedisTemplate stringRedisTemplate;

    public AgentToolController(CampusFacade campusFacade, SeckillVoucherMapper seckillVoucherMapper,
                               StringRedisTemplate stringRedisTemplate) {
        this.campusFacade = campusFacade;
        this.seckillVoucherMapper = seckillVoucherMapper;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /** 工具 1：查档口详情（只读） */
    @GetMapping("/stall/{id}")
    public Result<?> stall(@PathVariable("id") Long id) {
        return campusFacade.getStall(id);
    }

    /** 工具 2：按名称搜档口（只读） */
    @GetMapping("/stalls")
    public Result<?> stalls(@RequestParam(value = "keyword", required = false) String keyword,
                            @RequestParam(value = "current", defaultValue = "1") Integer current) {
        return campusFacade.searchStalls(keyword, current);
    }

    /** 工具 3：按分类/附近查档口（只读） */
    @GetMapping("/stalls/by-category")
    public Result<?> stallsByCategory(@RequestParam("categoryId") Integer categoryId,
                                      @RequestParam(value = "current", defaultValue = "1") Integer current,
                                      @RequestParam(value = "x", required = false) Double x,
                                      @RequestParam(value = "y", required = false) Double y) {
        return campusFacade.listStalls(categoryId, current, x, y);
    }

    /** 工具 4：查档口的套餐（只读） */
    @GetMapping("/meals")
    public Result<?> meals(@RequestParam("stallId") Long stallId) {
        return campusFacade.listMeals(stallId);
    }

    /**
     * 工具 6：秒杀预览（只读：库存/时间窗/是否已抢）。
     * 秒杀库存和已下单集合由 seckill-service 维护在 Redis（D4），这里只读不写。
     */
    @GetMapping("/seckill/preview")
    public Result<Map<String, Object>> seckillPreview(@RequestParam("mealId") Long mealId) {
        SeckillVoucher voucher = seckillVoucherMapper.selectById(mealId);
        if (voucher == null) {
            return Result.fail("该套餐不是秒杀套餐");
        }
        LocalDateTime now = LocalDateTime.now();
        boolean started = voucher.getBeginTime() == null || !now.isBefore(voucher.getBeginTime());
        boolean ended = voucher.getEndTime() != null && now.isAfter(voucher.getEndTime());
        String stockStr = stringRedisTemplate.opsForValue().get(RedisConstants.SECKILL_STOCK_KEY + mealId);
        Integer stock = parseStock(stockStr, voucher.getStock());
        UserDTO user = UserHolder.getUser();
        boolean alreadyBought = false;
        if (user != null && user.getId() != null) {
            Boolean member = stringRedisTemplate.opsForSet()
                    .isMember(RedisConstants.SECKILL_ORDER_KEY + mealId, user.getId().toString());
            alreadyBought = Boolean.TRUE.equals(member);
        }
        Map<String, Object> data = new HashMap<>();
        data.put("mealId", mealId);
        data.put("stock", stock);
        data.put("started", started);
        data.put("ended", ended);
        data.put("alreadyBought", alreadyBought);
        data.put("canSeckill", started && !ended && !alreadyBought && stock != null && stock > 0);
        return Result.ok(data);
    }

    private Integer parseStock(String stockStr, Integer fallback) {
        if (stockStr == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(stockStr);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
