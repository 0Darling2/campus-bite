package com.hmdp.catalog.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 秒杀 DB 库存扣减请求（MQ 事件 catalog.seckill.deduct 与内部 HTTP /internal/catalog/seckill/deduct 共用）。
 */
@Data
public class SeckillDeductRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 订单号（幂等键） */
    private Long orderId;
    /** 秒杀活动 ID */
    private Long voucherId;
}
