package com.hmdp.user.dto;

import lombok.Data;

/**
 * 登录请求体：手机号 + 验证码（password 字段为历史兼容保留）。
 */
@Data
public class LoginFormDTO {
    private String phone;
    private String code;
    private String password;
}
