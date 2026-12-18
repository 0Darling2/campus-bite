package com.hmdp.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 用户扩展资料（表 tb_user_info，主键是 user_id，不是自增）。
 */
@Data
@TableName("tb_user_info")
public class UserInfo implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "user_id", type = IdType.INPUT)
    private Long userId;

    private String city;
    private String introduce;
    private Integer fans;
    private Integer followee;
    private Integer gender;
    private LocalDate birthday;
    private Integer credits;
    private Integer level;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
