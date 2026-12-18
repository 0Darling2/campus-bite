package com.hmdp.catalog.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 秒杀活动元数据（给 seckill-service 做时间窗校验、消息快照和库存预热用）。
 * 数据来源：tb_voucher（title/shopId/payValue/status） + tb_seckill_voucher（stock/beginTime/endTime），
 * 两张表都属于 campus_catalog，由 catalog-service 通过内部接口提供，seckill-service 不直连数据库。
 */
@Data
public class SeckillVoucherMeta implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 秒杀活动 ID（= tb_voucher.id = tb_seckill_voucher.voucher_id） */
    private Long voucherId;
    /** 所属档口 ID（tb_voucher.shop_id） */
    private Long shopId;
    /** 套餐标题（下单明细的 dish_name 快照） */
    private String title;
    /** 套餐支付金额（分，下单金额快照） */
    private Long price;
    /** 抵扣金额（分，仅展示用） */
    private Long actualValue;
    /** 套餐状态 1 上架 0 下架 */
    private Integer status;
    /** DB 中的秒杀库存（仅在 Redis 库存 key 不存在时用于懒预热，不会覆盖已扣减的实时库存） */
    private Integer stock;
    /** 秒杀开始时间 */
    private LocalDateTime beginTime;
    /** 秒杀结束时间 */
    private LocalDateTime endTime;
}
