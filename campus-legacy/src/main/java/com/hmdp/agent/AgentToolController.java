package com.hmdp.agent;

import com.hmdp.campus.CampusFacade;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * AI 助手语义工具端点。所有端点不受白名单保护 → 自动被 LoginInterceptor 拦截，
 * 身份一律来自 UserHolder（由 token 还原），不接收请求体里的 userId，防自报身份越权。
 */
@RestController
@RequestMapping("/api/agent/tools")
public class AgentToolController {

    @Resource private CampusFacade campusFacade;
    @Resource private IUserService userService;
    @Resource private ISeckillVoucherService seckillVoucherService;
    @Resource private IVoucherOrderService voucherOrderService;
    @Resource private ApprovalService approvalService;
    @Resource private StringRedisTemplate stringRedisTemplate;

    /** 工具1：查档口详情（只读） */
    @GetMapping("/stall/{id}")
    public Result stall(@PathVariable Long id) throws InterruptedException {
        return campusFacade.getStall(id);
    }

    /** 工具2：按名称搜档口（只读） */
    @GetMapping("/stalls")
    public Result stalls(@RequestParam(value = "keyword", required = false) String keyword,
                         @RequestParam(value = "current", defaultValue = "1") Integer current) {
        return campusFacade.searchStalls(keyword, current);
    }

    /** 工具3：按分类/附近查档口（只读） */
    @GetMapping("/stalls/by-category")
    public Result stallsByCategory(@RequestParam("categoryId") Integer categoryId,
                                   @RequestParam(value = "current", defaultValue = "1") Integer current,
                                   @RequestParam(value = "x", required = false) Double x,
                                   @RequestParam(value = "y", required = false) Double y) {
        return campusFacade.listStalls(categoryId, current, x, y);
    }

    /** 工具4：查档口的套餐（只读） */
    @GetMapping("/meals")
    public Result meals(@RequestParam("stallId") Long stallId) {
        return campusFacade.listMeals(stallId);
    }

    /** 工具5：查我的签到天数（只读，身份来自 UserHolder） */
    @GetMapping("/sign/count")
    public Result signCount() {
        return userService.signCount();
    }

    /** 工具6：秒杀预览（只读：库存/时间窗/是否已抢） */
    @GetMapping("/seckill/preview")
    public Result seckillPreview(@RequestParam("mealId") Long mealId) {
        SeckillVoucher voucher = seckillVoucherService.getById(mealId);
        if (voucher == null) {
            return Result.fail("该套餐不是秒杀套餐");
        }
        LocalDateTime now = LocalDateTime.now();
        boolean started = voucher.getBeginTime() == null || !now.isBefore(voucher.getBeginTime());
        boolean ended = voucher.getEndTime() != null && now.isAfter(voucher.getEndTime());
        String stock = stringRedisTemplate.opsForValue().get(RedisConstants.SECKILL_STOCK_KEY + mealId);
        Long userId = UserHolder.getUser().getId();
        Boolean bought = stringRedisTemplate.opsForSet()
                .isMember("seckill:order:" + mealId, userId.toString());
        Map<String, Object> data = new HashMap<>();
        data.put("mealId", mealId);
        data.put("stock", stock == null ? voucher.getStock() : Integer.parseInt(stock));
        data.put("started", started);
        data.put("ended", ended);
        data.put("alreadyBought", Boolean.TRUE.equals(bought));
        data.put("canSeckill", started && !ended && !Boolean.TRUE.equals(bought)
                && (stock == null || Integer.parseInt(stock) > 0));
        return Result.ok(data);
    }

    /** 工具7：申请秒杀审批单（可逆，模型可调） */
    @PostMapping("/seckill/request-approval")
    public Result requestApproval(@RequestBody Map<String, Object> body) {
        Object mealIdObj = body.get("mealId");
        if (mealIdObj == null) {
            return Result.fail("缺少套餐id");
        }
        Long userId = UserHolder.getUser().getId();
        long mealId = Long.parseLong(mealIdObj.toString());
        long approvalId = approvalService.create(userId, mealId);
        Map<String, Object> data = new HashMap<>();
        data.put("approvalId", approvalId);
        data.put("tip", "秒杀为不可逆操作，已生成审批单，请在页面点击「批准」后执行");
        return Result.ok(data);
    }

    /** 工具8：执行秒杀（写操作，必须带一次性审批令牌） */
    @PostMapping("/seckill")
    public Result seckill(@RequestBody Map<String, Object> body,
                          @RequestHeader(value = "X-Approval-Token", required = false) String token) {
        if (token == null || token.isEmpty()) {
            return Result.fail("缺少审批令牌，秒杀为不可逆操作需人工批准");
        }
        Object mealIdObj = body.get("mealId");
        if (mealIdObj == null) {
            return Result.fail("缺少套餐id");
        }
        long mealId = Long.parseLong(mealIdObj.toString());
        Long userId = UserHolder.getUser().getId();
        try {
            approvalService.consume(token, userId, mealId);
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
        // 令牌核销成功才真正调用原秒杀逻辑（身份仍由 UserHolder 提供）
        return voucherOrderService.seckillVoucher(mealId);
    }
}
