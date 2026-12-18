package com.hmdp.catalog.dto;

import lombok.Data;

/**
 * 内部接口 POST /internal/catalog/stock/release 的请求体（也用于 MQ order.cancelled 消息体）。
 * 只需要 orderId：catalog 根据预占记录里保存的快照回补库存，并保证重复调用只回补一次。
 */
@Data
public class StockReleaseRequest {

    private Long orderId;
}
