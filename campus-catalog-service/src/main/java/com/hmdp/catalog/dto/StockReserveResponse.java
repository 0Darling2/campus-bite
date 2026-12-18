package com.hmdp.catalog.dto;

import lombok.Data;

import java.util.List;

/**
 * 预占成功响应：order-service 用它回填订单金额与明细快照。
 */
@Data
public class StockReserveResponse {

    private Long orderId;
    private Long stallId;
    /** 服务端计算的订单总额（分） */
    private Long amount;
    /** 状态：1 RESERVED */
    private Integer status;
    /** 菜品快照列表 */
    private List<StockReserveItemSnapshot> items;
}
