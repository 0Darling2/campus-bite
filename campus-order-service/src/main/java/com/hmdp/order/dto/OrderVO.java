package com.hmdp.order.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 订单视图对象（POST /campus/orders、GET /campus/orders/my 等统一返回这个结构）。
 * 字段名与设计文档 §6.3 示例保持一致：orderId/shopId/channel/status/amount/remark/items/createTime。
 */
@Data
public class OrderVO {

    private Long orderId;
    private Long shopId;
    /** 1 普通点餐 2 秒杀 */
    private Integer channel;
    /** 10 待接单 20 备餐中 30 已完成 40 已取消（status=0 内部态不对外暴露） */
    private Integer status;
    /** 订单总额（分） */
    private Long amount;
    private String remark;
    /** 取消/拒单原因（可选展示） */
    private String cancelReason;
    private List<OrderItemVO> items;
    private LocalDateTime createTime;
}
