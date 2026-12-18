package com.hmdp.admin.controller;

import com.hmdp.admin.service.OverviewService;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端聚合看板接口（/admin/overview，§6.5 / §3.6.5）。
 * 仅管理员（role=2）可访问：网关 /admin/** 预检 + @RequireRole(2) + 路径兜底。
 * 返回聚合后的平台统计（学生/商家/管理员、档口/菜品/套餐/秒杀活动、订单各状态与完成金额），
 * 下游部分不可用时 degraded=true 且 unavailable 列出缺失域。
 */
@RestController
@RequestMapping("/admin")
@RequireRole(2)
public class AdminOverviewController {

    private final OverviewService overviewService;

    public AdminOverviewController(OverviewService overviewService) {
        this.overviewService = overviewService;
    }

    @GetMapping("/overview")
    public Result<Map<String, Object>> overview(@RequestParam(value = "refresh", defaultValue = "false") boolean refresh) {
        return Result.ok(overviewService.overview(refresh));
    }
}
