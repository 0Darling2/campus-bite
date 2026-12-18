package com.hmdp.user.controller;

import com.hmdp.common.api.Result;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import com.hmdp.user.service.UserService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 助手只读工具：查询“我的连续签到天数”（/api/agent/tools/sign/**）。
 * <p>
 * 身份只来自网关注入的 UserHolder，不接受请求参数里的 userId；
 * 网关按路径把它路由到 user-service（而其余 /api/agent/tools/** 路由到 catalog-service）。
 */
@RestController
@RequestMapping("/api/agent/tools/sign")
@RequireRole
public class AgentSignController {

    private final UserService userService;

    public AgentSignController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/count")
    public Result<Integer> signCount() {
        UserDTO user = UserHolder.getUser();
        return user == null ? Result.ok(0) : userService.signCount(user.getId());
    }
}
