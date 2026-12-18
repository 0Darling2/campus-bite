package com.hmdp.catalog.dto;

import lombok.Data;

import java.util.List;

/**
 * 内部接口 POST /internal/catalog/stock/reserve 的请求体。
 * 由 order-service 在创建订单的 Saga 第 3 步调用；只接受服务端生成的 orderId 与原始购买项，
 * 价格/金额不在这里传（由 catalog 根据数据库价格计算）。
 */
@Data
public class StockReserveRequest {

    /** order-service 生成的订单号，同时作为预占幂等键 */
    private Long orderId;
    /** 下单学生 ID（仅记录） */
    private Long userId;
    /** 档口 ID */
    private Long stallId;
    /** 购买的菜品列表 */
    private List<Item> items;

    @Data
    public static class Item {
        private Long dishId;
        private Integer quantity;
    }
}
