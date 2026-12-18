package com.hmdp.user.controller;

import com.hmdp.common.api.Result;
import com.hmdp.common.auth.AuthHeaders;
import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import com.hmdp.user.dto.LoginFormDTO;
import com.hmdp.user.entity.User;
import com.hmdp.user.entity.UserInfo;
import com.hmdp.user.mapper.UserMapper;
import com.hmdp.user.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;

/**
 * 用户域对外接口（/user/**）。
 * <p>
 * 鉴权说明：网关对 /user/login、/user/code 放行匿名，其余 /user/** 需要 token；
 * 这里方法上的 {@code @RequireRole}（空值 = 仅需登录）是第二道保险，防止绕过网关直接调用。
 */
@Slf4j
@RestController
@RequestMapping("/user")
public class UserController {

    private final UserService userService;
    private final UserMapper userMapper;

    public UserController(UserService userService, UserMapper userMapper) {
        this.userService = userService;
        this.userMapper = userMapper;
    }

    /** 发送验证码（匿名白名单，网关已限流 5 次/分/手机号+IP） */
    @PostMapping("/code")
    public Result<String> sendCode(@RequestParam("phone") String phone) {
        return userService.sendCode(phone);
    }

    /** 验证码登录（匿名白名单），返回 token */
    @PostMapping("/login")
    public Result<String> login(@RequestBody LoginFormDTO loginForm) {
        return userService.login(loginForm);
    }

    /**
     * 登出：删除 Redis 中的 login:token:{token}。
     * 网关会把客户端原始的 authorization 头原样转发过来，这里据此定位要删除的 token。
     */
    @PostMapping("/logout")
    @RequireRole
    public Result<Void> logout(HttpServletRequest request) {
        String token = request.getHeader(AuthHeaders.AUTHORIZATION);
        return userService.logout(token);
    }

    /** 当前登录用户信息（身份来自网关注入的 X-User-* → UserHolder） */
    @GetMapping("/me")
    @RequireRole
    public Result<UserDTO> me() {
        return Result.ok(UserHolder.getUser());
    }

    /** 查询某个用户的扩展资料 */
    @GetMapping("/info/{id}")
    @RequireRole
    public Result<UserInfo> info(@PathVariable("id") Long userId) {
        return userService.info(userId);
    }

    /** 查询某个用户的基础信息（不返回手机号/密码等敏感字段） */
    @GetMapping("/{id}")
    @RequireRole
    public Result<UserDTO> queryUserById(@PathVariable("id") Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            return Result.ok();
        }
        UserDTO dto = new UserDTO();
        dto.setId(user.getId());
        dto.setNickName(user.getNickName());
        dto.setIcon(user.getIcon());
        dto.setRole(user.getRole());
        dto.setShopId(user.getShopId());
        return Result.ok(dto);
    }

    /** 今日签到 */
    @PostMapping("/sign")
    @RequireRole
    public Result<Void> sign() {
        UserDTO user = UserHolder.getUser();
        return user == null ? Result.fail("未登录") : userService.sign(user.getId());
    }

    /** 连续签到天数 */
    @GetMapping("/sign/count")
    @RequireRole
    public Result<Integer> signCount() {
        UserDTO user = UserHolder.getUser();
        return user == null ? Result.ok(0) : userService.signCount(user.getId());
    }
}
