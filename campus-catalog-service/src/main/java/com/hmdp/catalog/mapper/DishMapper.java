package com.hmdp.catalog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hmdp.catalog.entity.Dish;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * tb_dish Mapper。所有经过它的 SQL 都会被 MybatisConfig 中的租户插件检查/改写。
 */
public interface DishMapper extends BaseMapper<Dish> {

    /**
     * 条件扣减库存（防超卖的核心 SQL）。
     * <p>
     * 关键点：
     * <ul>
     *   <li>{@code stock >= #{qty}} 放在 WHERE 里，由 MySQL 行锁串行化并发扣减，
     *       影响行数=1 才算扣减成功，因此库存永远不会被扣成负数；</li>
     *   <li>显式带 shop_id 与 status=1，双重校验菜品归属档口且在售；</li>
     *   <li>不依赖应用层“先查库存再减”，避免并发下检查与扣减之间被插队。</li>
     * </ul>
     *
     * @return 影响行数；1=扣减成功，0=库存不足/已下架/不属于该档口
     */
    @Update("UPDATE tb_dish SET stock = stock - #{qty}, update_time = NOW() " +
            "WHERE id = #{dishId} AND shop_id = #{shopId} AND status = 1 AND stock >= #{qty}")
    int deductStock(@Param("dishId") Long dishId, @Param("shopId") Long shopId, @Param("qty") int qty);

    /**
     * 回补库存（订单取消/拒单/超时释放预占时调用）。
     * 幂等由上层 tb_stock_reservation 的条件状态更新保证（同一预占只会回补一次）。
     */
    @Update("UPDATE tb_dish SET stock = stock + #{qty}, update_time = NOW() " +
            "WHERE id = #{dishId} AND shop_id = #{shopId}")
    int restoreStock(@Param("dishId") Long dishId, @Param("shopId") Long shopId, @Param("qty") int qty);
}
