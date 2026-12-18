package com.hmdp.order.dto;

import lombok.Data;

/**
 * 订单明细视图对象（接口返回给前端）。
 */
@Data
public class OrderItemVO {

    private Long dishId;
    private Long voucherId;
    private String dishName;
    private Long price;
    private Integer quantity;
    private Long subtotal;
}
