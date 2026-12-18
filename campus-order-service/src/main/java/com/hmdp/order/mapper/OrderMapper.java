package com.hmdp.order.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hmdp.order.entity.Order;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * tb_order Mapper。所有 SQL 都会被 MybatisConfig 的租户插件检查/改写：
 * 商家模式下自动追加 shop_id 条件，平台/学生模式跳过（业务 SQL 显式写 user_id）。
 */
public interface OrderMapper extends BaseMapper<Order> {

    /**
     * 库存预占成功后，把订单从内部中间态 0(CREATING) 条件更新为 10(待接单)，并回填金额。
     * 使用条件 UPDATE（WHERE status=0）而不是先查后改：
     * 与对账任务/并发请求同时处理同一订单时，只有一方能成功，防止重复插入明细。
     *
     * @return 影响行数；1=回填成功，0=订单状态已变化
     */
    @Update("UPDATE tb_order SET status = 10, amount = #{amount}, update_time = NOW() " +
            "WHERE id = #{orderId} AND status = 0")
    int completeCreating(@Param("orderId") Long orderId, @Param("amount") Long amount);

    /** D5 看板统计：已完成订单总金额（分）；无数据返回 0，不返回 null */
    @Select("SELECT COALESCE(SUM(amount), 0) FROM tb_order WHERE status = 30 AND channel IN (1, 2)")
    Long sumCompletedAmount();
}
