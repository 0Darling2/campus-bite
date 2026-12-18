package com.hmdp.order.dto;

import lombok.Data;

/**
 * catalog-service 预占接口返回的菜品快照（order-service 侧反序列化用）。
 * 下单时以此为唯一可信来源写入 tb_order_item，客户端传的菜名/价格全部忽略。
 */
@Data
public class StockItemSnapshot {

    private Long dishId;
    private String dishName;
    private Long price;
    private Integer quantity;
    private Long subtotal;
}
