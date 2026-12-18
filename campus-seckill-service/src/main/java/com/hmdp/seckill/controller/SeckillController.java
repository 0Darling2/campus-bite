package com.hmdp.seckill.controller;

import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import com.hmdp.seckill.service.SeckillService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 秒杀入口（保持既有路径 POST /voucher-order/seckill/{id}，§6.3）。
 * <p>
 * 鉴权：@RequireRole(0) 仅学生；网关同时做 role=0 预检 + 5 次/秒/用户限流。
 * 身份：userId 只取 UserHolder（网关注入的 X-User-* 还原），不接受任何客户端 userId 参数。
 * 成功返回订单号 Long（订单异步落库，前端查 /campus/orders/my 确认）。
 */
@RestController
@RequestMapping("/voucher-order")
@RequireRole(0)
public class SeckillController {

    private final SeckillService seckillService;

    public SeckillController(SeckillService seckillService) {
        this.seckillService = seckillService;
    }

    @PostMapping("/seckill/{id}")
    public Result<Long> seckill(@PathVariable("id") Long voucherId) {
        UserDTO user = UserHolder.getUser();
        Long userId = user == null ? null : user.getId();
        return seckillService.seckill(voucherId, userId);
    }
}
