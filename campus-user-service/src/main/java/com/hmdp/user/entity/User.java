package com.hmdp.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 账号实体（表 tb_user，位于 campus_user schema）。
 * role 是权限判断的唯一来源：0 学生（默认）/ 1 商家（必须绑定 shopId）/ 2 管理员。
 */
@Data
@TableName("tb_user")
public class User implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 手机号（唯一），登录账号 */
    private String phone;

    /** 密码（保留字段，当前登录使用验证码） */
    private String password;

    private String nickName;

    private String icon = "";

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** 0 学生 / 1 商家 / 2 管理员 */
    private Integer role;

    /** 商家归属档口（租户 ID），仅 role=1 有值 */
    private Long shopId;
}
