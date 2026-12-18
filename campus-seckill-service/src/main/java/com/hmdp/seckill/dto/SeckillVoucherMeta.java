package com.hmdp.seckill.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 秒杀活动元数据（catalog-service 内部接口返回，seckill-service 做短 TTL 缓存）。
 * 不下发客户端，仅用于时间窗校验、取店端/标题/价格快照与库存懒预热。
 */
@Data
public class SeckillVoucherMeta implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long voucherId;
    private Long shopId;
    private String title;
    /** 支付金额（分） */
    private Long price;
    private Long actualValue;
    /** 1 上架 0 下架 */
    private Integer status;
    /** DB 当前库存（只在 Redis 库存 key 不存在时用于 setIfAbsent 预热） */
    private Integer stock;
    private LocalDateTime beginTime;
    private LocalDateTime endTime;
}
