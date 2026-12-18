package com.hmdp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("tb_dish")
public class Dish implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 租户ID，由登录态/租户插件注入，不接受客户端自报 */
    private Long shopId;
    private String name;
    /** 价格（分） */
    private Long price;
    private Integer categoryId;
    /** 0不辣 1微辣 2中辣 3特辣 */
    private Integer spicyLevel;
    private Integer isHalal;
    private String allergens;
    private String ingredients;
    private String mealPeriod;
    private String description;
    /** 1在售 0下架 */
    private Integer status;
    private Integer stock;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
