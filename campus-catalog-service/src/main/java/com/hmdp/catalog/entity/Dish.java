package com.hmdp.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 菜品实体（表 tb_dish，位于 campus_catalog schema，是租户表）。
 * <p>
 * shopId 是租户字段：查询/更新时由 MyBatis-Plus 租户插件自动追加 shop_id 条件；
 * 新增时由业务代码从 TenantContext 取当前商家 shopId 写入，绝不接受客户端 body 里的 shopId。
 */
@Data
@TableName("tb_dish")
public class Dish implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 租户 ID（档口 ID） */
    private Long shopId;
    private String name;
    /** 价格，单位：分 */
    private Long price;
    private Integer categoryId;
    /** 0 不辣 1 微辣 2 中辣 3 特辣 */
    private Integer spicyLevel;
    private Integer isHalal;
    /** 过敏原，逗号分隔字符串（对外 DishVO 会转成数组） */
    private String allergens;
    private String ingredients;
    /** 供餐时段，逗号分隔字符串（对外 DishVO 会转成数组） */
    private String mealPeriod;
    private String description;
    /** 1 在售 0 下架 */
    private Integer status;
    private Integer stock;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
