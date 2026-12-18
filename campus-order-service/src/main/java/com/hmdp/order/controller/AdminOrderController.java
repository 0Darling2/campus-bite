package com.hmdp.order.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.order.dto.OrderVO;
import com.hmdp.order.service.OrderService;
import org.springframework.web.bind.annotation.*;

/**
 * 管理员订单审计接口（/admin/orders/**，§6.5）。
 * <p>
 * 管理员只看不管经营：这里只有只读查询，没有接单/改状态等写接口（那些归商家）。
 * RoleAuthInterceptor 对 /admin/** 注入 PLATFORM 模式，租户插件跳过过滤，可看全平台订单。
 */
@RestController
@RequestMapping("/admin/orders")
@RequireRole(2)
public class AdminOrderController {

    private final OrderService orderService;

    public AdminOrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /** 全平台订单分页（含明细；可按 status 筛选，内部态 status=0 不展示） */
    @GetMapping
    public Result<Page<OrderVO>> list(@RequestParam(value = "current", defaultValue = "1") Integer current,
                                      @RequestParam(value = "size", defaultValue = "10") Integer size,
                                      @RequestParam(value = "status", required = false) Integer status) {
        return orderService.adminOrders(status, current, size);
    }
}
