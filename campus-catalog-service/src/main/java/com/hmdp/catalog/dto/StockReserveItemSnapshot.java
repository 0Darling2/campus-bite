package com.hmdp.catalog.dto;

import lombok.Data;

/**
 * 预占成功后返回给 order-service 的菜品快照（也用于持久化到 tb_stock_reservation.items_json）。
 * order-service 会把它原样写入 tb_order_item，保证订单历史不受菜品后续改价/改名影响。
 */
@Data
public class StockReserveItemSnapshot {

    private Long dishId;
    /** 下单时的菜名快照 */
    private String dishName;
    /** 下单时的单价快照（分），以数据库价格为准 */
    private Long price;
    private Integer quantity;
    /** 小计 = price * quantity */
    private Long subtotal;
}
