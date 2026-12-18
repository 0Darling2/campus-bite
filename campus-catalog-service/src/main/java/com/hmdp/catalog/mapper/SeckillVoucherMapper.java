package com.hmdp.catalog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hmdp.catalog.entity.SeckillVoucher;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * tb_seckill_voucher Mapper。
 */
public interface SeckillVoucherMapper extends BaseMapper<SeckillVoucher> {

    /**
     * 秒杀 DB 库存条件扣减（D4）：只有 stock > 0 才会成功，避免并发/重试把库存扣成负数。
     * 返回影响行数：1 表示扣减成功；0 表示库存不足（可能 Redis 与 DB 漂移，调用方需告警/回滚）。
     * 注意：tb_seckill_voucher 不是租户表（没有 shop_id），不参与租户插件改写。
     */
    @Update("UPDATE tb_seckill_voucher SET stock = stock - 1, update_time = NOW() "
            + "WHERE voucher_id = #{voucherId} AND stock > 0")
    int deductStock(@Param("voucherId") Long voucherId);
}
