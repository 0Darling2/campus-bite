package com.hmdp.order.dto;

import lombok.Data;

import java.util.List;

/**
 * 学生普通下单请求体（POST /campus/orders）。
 * 注意：这里没有 userId、没有价格字段——用户身份来自网关透传的 UserHolder，
 * 金额由 catalog-service 按数据库价格计算，客户端传什么都不信。
 */
@Data
public class CreateOrderRequest {

    /** 档口 ID（一单只能来自一个档口） */
    private Long stallId;

    /** 购买项列表 */
    private List<Item> items;

    /** 客户端生成的幂等键（UUID 等），同一用户重复提交同一 key 只会成功创建一单 */
    private String idempotencyKey;

    /** 备注（可选，最长 255） */
    private String remark;

    @Data
    public static class Item {
        private Long dishId;
        private Integer quantity;
    }
}
