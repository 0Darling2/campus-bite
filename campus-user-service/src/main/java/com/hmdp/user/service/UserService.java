package com.hmdp.user.service;

import com.hmdp.common.api.Result;
import com.hmdp.user.dto.LoginFormDTO;
import com.hmdp.user.entity.UserInfo;

/**
 * 用户域业务接口（登录/验证码/签到/资料）。
 */
public interface UserService {

    /** 生成并保存验证码（dev 开关打开时会在响应 data 中回显，便于联调与自动化验收）。 */
    Result<String> sendCode(String phone);

    /** 验证码登录：校验验证码 → 查/建用户 → 写 Redis token Hash → 返回 token。 */
    Result<String> login(LoginFormDTO form);

    /** 删除 Redis 中的登录态，使旧 token 立即失效。 */
    Result<Void> logout(String token);

    /** 当前用户签到（BitMap：sign:{userId}:yyyyMM 的第 dayOfMonth-1 位）。 */
    Result<Void> sign(Long userId);

    /** 统计当前用户本月截至今天的连续签到天数。 */
    Result<Integer> signCount(Long userId);

    /** 查询用户扩展资料。 */
    Result<UserInfo> info(Long userId);
}
