package com.hmdp.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 秒杀 DB 库存扣减幂等记录（表 tb_seckill_deduction，campus_catalog schema，非租户表）。
 * <p>
 * D4 三服务链路：seckill-service（Redis+Lua 预扣）→ order-service（落单后发 catalog.seckill.deduct）
 * → catalog-service（本表去重 + 条件 UPDATE tb_seckill_voucher.stock - 1）。
 * order_id 是主键，所以重复消息/重复 HTTP 补偿调用最多只会成功插入并扣减一次。
 */
@Data
@TableName("tb_seckill_deduction")
public class SeckillDeduction implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 订单号（幂等键；非自增，必须 INPUT） */
    @TableId(value = "order_id", type = IdType.INPUT)
    private Long orderId;

    /** 秒杀活动 ID（对应 tb_seckill_voucher.voucher_id） */
    private Long voucherId;

    private LocalDateTime createTime;
}
