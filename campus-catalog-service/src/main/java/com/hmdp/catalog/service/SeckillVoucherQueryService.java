package com.hmdp.catalog.service;

import com.hmdp.catalog.dto.SeckillVoucherMeta;
import com.hmdp.catalog.entity.SeckillVoucher;
import com.hmdp.catalog.entity.Voucher;
import com.hmdp.catalog.mapper.SeckillVoucherMapper;
import com.hmdp.catalog.mapper.VoucherMapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 秒杀活动元数据只读查询（D4，供 seckill-service 内部调用）。
 * 数据属主是 catalog-service：seckill-service 不连库，通过 /internal/catalog/seckill-vouchers/** 获取。
 */
@Service
public class SeckillVoucherQueryService {

    private final VoucherMapper voucherMapper;
    private final SeckillVoucherMapper seckillVoucherMapper;

    public SeckillVoucherQueryService(VoucherMapper voucherMapper, SeckillVoucherMapper seckillVoucherMapper) {
        this.voucherMapper = voucherMapper;
        this.seckillVoucherMapper = seckillVoucherMapper;
    }

    /** 查询单个秒杀活动元数据；不存在（或不是秒杀套餐）返回 Result.fail。 */
    public Result<SeckillVoucherMeta> getMeta(Long voucherId) {
        if (voucherId == null) {
            return Result.fail("缺少 voucherId");
        }
        // 内部接口不经过 RoleAuthInterceptor，显式声明平台上下文以符合租户插件 fail-closed 约定
        return TenantContext.runAsPlatform(() -> {
            SeckillVoucherMeta meta = loadMeta(voucherId);
            return meta == null ? Result.fail("秒杀套餐不存在") : Result.ok(meta);
        });
    }

    /** 列出所有秒杀活动元数据（seckill-service 启动时按 stock 预热 seckill:stock:{id}，用 setIfAbsent 不覆盖实时库存）。 */
    public Result<List<SeckillVoucherMeta>> listMeta() {
        return TenantContext.runAsPlatform(() -> {
            List<SeckillVoucher> seckillVouchers = seckillVoucherMapper.selectList(null);
            List<SeckillVoucherMeta> list = new ArrayList<>();
            if (seckillVouchers != null) {
                for (SeckillVoucher sv : seckillVouchers) {
                    SeckillVoucherMeta meta = toMeta(sv, voucherMapper.selectById(sv.getVoucherId()));
                    if (meta != null) {
                        list.add(meta);
                    }
                }
            }
            return Result.ok(list);
        });
    }

    private SeckillVoucherMeta loadMeta(Long voucherId) {
        SeckillVoucher sv = seckillVoucherMapper.selectById(voucherId);
        if (sv == null) {
            return null;
        }
        Voucher voucher = voucherMapper.selectById(voucherId);
        return toMeta(sv, voucher);
    }

    private SeckillVoucherMeta toMeta(SeckillVoucher sv, Voucher voucher) {
        if (sv == null || voucher == null) {
            return null;
        }
        SeckillVoucherMeta meta = new SeckillVoucherMeta();
        meta.setVoucherId(sv.getVoucherId());
        meta.setShopId(voucher.getShopId());
        meta.setTitle(voucher.getTitle());
        meta.setPrice(voucher.getPayValue());
        meta.setActualValue(voucher.getActualValue());
        meta.setStatus(voucher.getStatus());
        meta.setStock(sv.getStock());
        meta.setBeginTime(sv.getBeginTime());
        meta.setEndTime(sv.getEndTime());
        return meta;
    }
}
