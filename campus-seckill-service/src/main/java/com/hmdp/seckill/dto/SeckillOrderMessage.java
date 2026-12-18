package com.hmdp.seckill.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 秒杀落单消息体（发往 campus.order / seckill.order.create，order-service 消费落 tb_order channel=2）。
 * 字段都是下单瞬间快照；userId 来自网关身份，price/shopId/title 来自 catalog 元数据，不信任客户端。
 */
@Data
public class SeckillOrderMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long orderId;
    private Long userId;
    private Long voucherId;
    private Long shopId;
    private String title;
    /** 套餐支付金额（分），作为订单金额与明细单价快照 */
    private Long price;
}
