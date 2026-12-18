package com.hmdp.order.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import com.hmdp.order.dto.CreateOrderRequest;
import com.hmdp.order.dto.OrderVO;
import com.hmdp.order.service.OrderService;
import org.springframework.web.bind.annotation.*;

/**
 * 学生侧订单接口（/campus/orders/**，§6.3）。
 * <p>
 * 鉴权：@RequireRole(0) 仅学生可用；网关已预检 role=0，下游 RoleAuthInterceptor 再校验一次。
 * 身份：userId 只从 UserHolder（网关注入的 X-User-* 还原）取，请求体/查询参数里不接受 userId。
 */
@RestController
@RequestMapping("/campus/orders")
@RequireRole(0)
public class CampusOrderController {

    private final OrderService orderService;

    public CampusOrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /** 普通下单：{stallId, items:[{dishId, quantity}], idempotencyKey, remark?} → OrderVO */
    @PostMapping
    public Result<OrderVO> create(@RequestBody CreateOrderRequest request) {
        return orderService.create(currentUserId(), request);
    }

    /** 我的订单分页（普通 + 秒杀统一查 tb_order，过滤内部态 status=0） */
    @GetMapping("/my")
    public Result<Page<OrderVO>> my(@RequestParam(value = "status", required = false) Integer status,
                                    @RequestParam(value = "current", defaultValue = "1") Integer current,
                                    @RequestParam(value = "size", defaultValue = "10") Integer size) {
        return orderService.myOrders(currentUserId(), status, current, size);
    }

    /** 我的订单详情（非本人统一返回“订单不存在”） */
    @GetMapping("/{orderId}")
    public Result<OrderVO> detail(@PathVariable("orderId") Long orderId) {
        return orderService.myOrder(currentUserId(), orderId);
    }

    /** 取消订单（仅本人 status=10 的普通单；成功后异步释放库存） */
    @PostMapping("/{orderId}/cancel")
    public Result<OrderVO> cancel(@PathVariable("orderId") Long orderId) {
        return orderService.cancelByStudent(currentUserId(), orderId);
    }

    /** 从 ThreadLocal 取当前登录用户 ID；网关身份校验已保证登录，这里仍做空值兜底。 */
    private Long currentUserId() {
        UserDTO user = UserHolder.getUser();
        return user == null ? null : user.getId();
    }
}
