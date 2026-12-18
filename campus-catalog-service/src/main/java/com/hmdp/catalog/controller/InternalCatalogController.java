package com.hmdp.catalog.controller;

import com.hmdp.catalog.dto.SeckillDeductRequest;
import com.hmdp.catalog.dto.SeckillVoucherMeta;
import com.hmdp.catalog.dto.StockReleaseRequest;
import com.hmdp.catalog.dto.StockReserveRequest;
import com.hmdp.catalog.dto.StockReserveResponse;
import com.hmdp.catalog.entity.Shop;
import com.hmdp.catalog.entity.StockReservation;
import com.hmdp.catalog.mapper.ShopMapper;
import com.hmdp.catalog.service.CatalogStatsService;
import com.hmdp.catalog.service.SeckillDeductionService;
import com.hmdp.catalog.service.SeckillVoucherQueryService;
import com.hmdp.catalog.service.StockReservationService;
import com.hmdp.common.api.Result;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 目录域内部接口（/internal/catalog/**），只允许其他服务携带 X-Internal-Token 调用；
 * 网关对外不路由 /internal/**。
 * D2：档口存在性/名称查询（给 user-service 绑定商家、补 stall_name 用）；
 * D3：普通订单库存预占/释放/查询（给 order-service 的分布式下单 Saga 用）；
 * D4：秒杀活动元数据查询（给 seckill-service 做时间窗校验/预热）+ 秒杀 DB 库存扣减（MQ 消费/HTTP 兜底）。
 */
@RestController
@RequestMapping("/internal/catalog")
public class InternalCatalogController {

    private final ShopMapper shopMapper;
    private final StockReservationService stockReservationService;
    private final SeckillVoucherQueryService seckillVoucherQueryService;
    private final SeckillDeductionService seckillDeductionService;
    private final CatalogStatsService catalogStatsService;

    public InternalCatalogController(ShopMapper shopMapper,
                                     StockReservationService stockReservationService,
                                     SeckillVoucherQueryService seckillVoucherQueryService,
                                     SeckillDeductionService seckillDeductionService,
                                     CatalogStatsService catalogStatsService) {
        this.shopMapper = shopMapper;
        this.stockReservationService = stockReservationService;
        this.seckillVoucherQueryService = seckillVoucherQueryService;
        this.seckillDeductionService = seckillDeductionService;
        this.catalogStatsService = catalogStatsService;
    }

    /** D5 目录域聚合统计（admin-service BFF 看板用）：档口/菜品/在售菜品/套餐/秒杀活动数量 */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        return catalogStatsService.stats();
    }

    /** 校验档口是否存在（user-service 绑定商家时调用，替代跨库查询 tb_shop） */
    @GetMapping("/shops/{id}/exists")
    public Result<Boolean> shopExists(@PathVariable("id") Long id) {
        return Result.ok(id != null && shopMapper.selectById(id) != null);
    }

    /** 批量查询档口名称：返回 {"1":"川香小炒（一食堂）", ...} */
    @GetMapping("/shops/names")
    public Result<Map<Long, String>> shopNames(@RequestParam("ids") String ids) {
        Map<Long, String> result = new HashMap<>();
        List<Long> idList = new ArrayList<>();
        for (String part : ids.split(",")) {
            String s = part.trim();
            if (s.isEmpty()) {
                continue;
            }
            try {
                idList.add(Long.valueOf(s));
            } catch (NumberFormatException ignored) {
                // 忽略非法 id
            }
            if (idList.size() >= 200) {
                break;
            }
        }
        if (!idList.isEmpty()) {
            List<Shop> shops = shopMapper.selectBatchIds(idList);
            for (Shop shop : shops) {
                result.put(shop.getId(), shop.getName());
            }
        }
        return Result.ok(result);
    }

    /**
     * 普通订单库存预占（Saga 第 3 步）。
     * 成功 data 返回菜品快照与金额；业务拒绝（菜品不存在/下架/跨档口/库存不足）返回 success=false + 原因。
     */
    @PostMapping("/stock/reserve")
    public Result<StockReserveResponse> reserveStock(@RequestBody StockReserveRequest request) {
        return stockReservationService.reserve(request);
    }

    /**
     * 释放预占（订单取消/拒单/超时；本地 MQ 未启用时 order-service 在事务提交后直接调用它做补偿）。
     * 幂等：重复调用不会重复回补库存。
     */
    @PostMapping("/stock/release")
    public Result<Void> releaseStock(@RequestBody StockReleaseRequest request) {
        return stockReservationService.release(request == null ? null : request.getOrderId());
    }

    /** 查询某订单的预占记录（order-service 对账任务用；不存在时 data=null）。 */
    @GetMapping("/stock/reservation/{orderId}")
    public Result<StockReservation> getReservation(@PathVariable("orderId") Long orderId) {
        return stockReservationService.getReservation(orderId);
    }

    // ======================== D4：秒杀活动元数据 & DB 库存扣减 ========================

    /** 查询单个秒杀活动元数据（seckill-service 做时间窗校验、取档口/标题/价格快照、懒预热 Redis 库存）。 */
    @GetMapping("/seckill-vouchers/{voucherId}")
    public Result<SeckillVoucherMeta> getSeckillVoucher(@PathVariable("voucherId") Long voucherId) {
        return seckillVoucherQueryService.getMeta(voucherId);
    }

    /** 列出全部秒杀活动元数据（seckill-service 启动时预热 seckill:stock:{id}，setIfAbsent 不覆盖实时库存）。 */
    @GetMapping("/seckill-vouchers")
    public Result<List<SeckillVoucherMeta>> listSeckillVouchers() {
        return seckillVoucherQueryService.listMeta();
    }

    /**
     * 秒杀 DB 库存扣减（order-service 在 MQ 发送失败时的内部 HTTP 兜底；正常走 MQ 队列 catalog.seckill.deduct）。
     * 幂等：同一 orderId 重复调用只会扣减一次。
     */
    @PostMapping("/seckill/deduct")
    public Result<Boolean> deductSeckillStock(@RequestBody SeckillDeductRequest request) {
        return seckillDeductionService.deduct(request);
    }
}
