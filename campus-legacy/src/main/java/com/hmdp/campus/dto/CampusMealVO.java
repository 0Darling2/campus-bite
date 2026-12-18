package com.hmdp.campus.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 校园点餐平台 · 套餐视图对象
 * 对应领域概念：套餐/代金套餐（原优惠券 Voucher 换皮）
 */
@Data
public class CampusMealVO {
    private Long mealId;
    private Long stallId;
    private String mealName;
    private String subtitle;
    private String rules;
    /** 支付金额（分） */
    private Long payValue;
    /** 抵扣金额（分） */
    private Long actualValue;
    /** 0=普通套餐 1=秒杀套餐 */
    private Integer type;
    private Integer stock;
    private LocalDateTime beginTime;
    private LocalDateTime endTime;
}
