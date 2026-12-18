package com.hmdp.order.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.order.dto.OrderVO;
import com.hmdp.order.service.OrderService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 商家订单管理接口（/merchant/orders/**，§6.4）。
 * <p>
 * 租户隔离：RoleAuthInterceptor 识别 /merchant/** 后进入 MERCHANT 模式并注入当前商家 shopId，
 * MyBatis-Plus 租户插件自动给 tb_order/tb_order_item 的每条 SQL 追加 shop_id 条件；
 * 所以接口不接收 shopId，商家 B 查/接/拒商家 A 的订单都会“查不到”，不泄露订单是否存在。
 */
@RestController
@RequestMapping("/merchant/orders")
@RequireRole(1)
public class MerchantOrderController {

    private final OrderService orderService;

    public MerchantOrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /** 本档口订单分页（含明细） */
    @GetMapping
    public Result<Page<OrderVO>> list(@RequestParam(value = "status", required = false) Integer status,
                                      @RequestParam(value = "current", defaultValue = "1") Integer current,
                                      @RequestParam(value = "size", defaultValue = "10") Integer size) {
        return orderService.merchantOrders(status, current, size);
    }

    /** 本档口订单详情；别家档口的订单返回“订单不存在或不属于当前档口” */
    @GetMapping("/{orderId}")
    public Result<OrderVO> detail(@PathVariable("orderId") Long orderId) {
        return orderService.merchantOrder(orderId);
    }

    /** 接单：10 待接单 → 20 备餐中（条件更新，非法状态返回失败） */
    @PostMapping("/{orderId}/accept")
    public Result<OrderVO> accept(@PathVariable("orderId") Long orderId) {
        return orderService.accept(orderId);
    }

    /** 完成：20 备餐中 → 30 已完成 */
    @PostMapping("/{orderId}/complete")
    public Result<OrderVO> complete(@PathVariable("orderId") Long orderId) {
        return orderService.complete(orderId);
    }

    /** 拒单：10 → 40，事务提交后通知 catalog 释放库存；可带 {"reason": "..."} */
    @PostMapping("/{orderId}/reject")
    public Result<OrderVO> reject(@PathVariable("orderId") Long orderId,
                                  @RequestBody(required = false) Map<String, Object> body) {
        String reason = null;
        if (body != null && body.get("reason") != null) {
            reason = String.valueOf(body.get("reason"));
        }
        return orderService.reject(orderId, reason);
    }
}
