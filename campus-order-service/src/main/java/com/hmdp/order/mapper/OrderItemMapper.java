package com.hmdp.order.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hmdp.order.entity.OrderItem;

/**
 * tb_order_item Mapper（租户表，带冗余 shop_id 列）。
 */
public interface OrderItemMapper extends BaseMapper<OrderItem> {
}
