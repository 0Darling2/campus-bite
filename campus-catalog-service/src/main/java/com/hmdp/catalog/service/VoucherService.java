package com.hmdp.catalog.service;

import com.hmdp.catalog.entity.Voucher;
import com.hmdp.catalog.mapper.VoucherMapper;
import com.hmdp.common.api.Result;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 套餐查询：查询某档口在售套餐（含秒杀库存与时间窗）。
 */
@Service
public class VoucherService {

    private final VoucherMapper voucherMapper;

    public VoucherService(VoucherMapper voucherMapper) {
        this.voucherMapper = voucherMapper;
    }

    public Result<List<Voucher>> queryVoucherOfShop(Long shopId) {
        return Result.ok(voucherMapper.queryVoucherOfShop(shopId));
    }
}
