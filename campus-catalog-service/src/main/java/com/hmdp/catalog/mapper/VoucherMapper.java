package com.hmdp.catalog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hmdp.catalog.entity.Voucher;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * tb_voucher Mapper；queryVoucherOfShop 的 SQL 在 resources/mapper/VoucherMapper.xml
 * （会 LEFT JOIN tb_seckill_voucher 带出秒杀库存与时间窗，两张表都属于 campus_catalog）。
 */
public interface VoucherMapper extends BaseMapper<Voucher> {

    List<Voucher> queryVoucherOfShop(@Param("shopId") Long shopId);
}
