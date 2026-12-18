package com.hmdp.order.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;

/**
 * 订单明细（表 tb_order_item，租户表）。
 * <p>
 * dishName / price / subtotal 都是下单瞬间的快照，不随菜品后续改价、改名、下架变化；
 * shopId 冗余在这里，目的是让单表租户插件也能对明细表自动追加 shop_id 过滤。
 */
@Data
@TableName("tb_order_item")
public class OrderItem implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long orderId;

    /** 冗余租户列，供租户插件过滤 */
    private Long shopId;

    /** 普通点餐菜品 ID；秒杀单可为空 */
    private Long dishId;

    /** 秒杀套餐活动 ID（channel=2 时有值） */
    private Long voucherId;

    /** 下单时菜名快照 */
    private String dishName;

    /** 下单时单价快照（分） */
    private Long price;

    private Integer quantity;

    /** 小计 = price * quantity */
    private Long subtotal;
}
