package com.hmdp.order.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.tenant.TenantContext;
import com.hmdp.order.entity.Order;
import com.hmdp.order.mapper.OrderMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 订单域内部接口（D5）：供 admin-service BFF 聚合看板统计。
 * 只读聚合数字，不返回订单明细/用户隐私；数据所有权仍在 order-service。
 * tb_order 是租户表，必须在 PLATFORM 上下文下做全平台统计。
 */
@RestController
@RequestMapping("/internal/order")
public class InternalOrderController {

    private final OrderMapper orderMapper;

    public InternalOrderController(OrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }

    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        return TenantContext.runAsPlatform(() -> {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("orders", count(new QueryWrapper<>()));
            data.put("normalOrders", count(new QueryWrapper<Order>().eq("channel", Order.CHANNEL_NORMAL)));
            data.put("seckillOrders", count(new QueryWrapper<Order>().eq("channel", Order.CHANNEL_SECKILL)));
            data.put("creating", count(new QueryWrapper<Order>().eq("status", Order.STATUS_CREATING)));
            data.put("waitingAccept", count(new QueryWrapper<Order>().eq("status", Order.STATUS_WAITING_ACCEPT)));
            data.put("preparing", count(new QueryWrapper<Order>().eq("status", Order.STATUS_PREPARING)));
            data.put("completed", count(new QueryWrapper<Order>().eq("status", Order.STATUS_COMPLETED)));
            data.put("cancelled", count(new QueryWrapper<Order>().eq("status", Order.STATUS_CANCELLED)));
            Long amount = orderMapper.sumCompletedAmount();
            data.put("completedAmount", amount == null ? 0L : amount);
            return Result.ok(data);
        });
    }

    private long count(QueryWrapper<Order> wrapper) {
        Integer c = orderMapper.selectCount(wrapper);
        return c == null ? 0L : c.longValue();
    }
}
