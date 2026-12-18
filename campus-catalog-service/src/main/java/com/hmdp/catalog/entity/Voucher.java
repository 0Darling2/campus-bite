package com.hmdp.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 套餐实体（表 tb_voucher，旧“优惠券”表换皮）。
 * stock/beginTime/endTime 来自 tb_seckill_voucher 联表查询，不是 tb_voucher 的列。
 */
@Data
@TableName("tb_voucher")
public class Voucher implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    /** 所属档口 ID */
    private Long shopId;
    private String title;
    private String subTitle;
    private String rules;
    /** 支付金额（分） */
    private Long payValue;
    /** 抵扣金额（分） */
    private Long actualValue;
    /** 0 普通套餐 1 秒杀套餐 */
    private Integer type;
    private Integer status;

    @TableField(exist = false)
    private Integer stock;
    @TableField(exist = false)
    private LocalDateTime beginTime;
    @TableField(exist = false)
    private LocalDateTime endTime;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
