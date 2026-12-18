package com.hmdp.dto;

import lombok.Data;

@Data
public class UserDTO {
    private Long id;
    private String nickName;
    private String icon;
    /** 0学生 1商家 2管理员 */
    private Integer role;
    /** 商家归属档口（租户ID），登录态下发，不接受客户端自报 */
    private Long shopId;
}
