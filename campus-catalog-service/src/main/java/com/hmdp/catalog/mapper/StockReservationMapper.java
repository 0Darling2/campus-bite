package com.hmdp.catalog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hmdp.catalog.entity.StockReservation;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 库存预占记录 Mapper。
 * <p>
 * 注意：tb_stock_reservation 是租户表，所有 SQL 都会经过租户插件。
 * 本服务的内部接口/ MQ 消费者统一在 TenantContext.runAsPlatform(...) 中调用，
 * 属于“系统内部任务”的显式平台模式，不做商家隔离（order_id 本身全局唯一）。
 */
public interface StockReservationMapper extends BaseMapper<StockReservation> {

    /**
     * 把预占记录从 RESERVED(1) 条件更新为 RELEASED(2)。
     * <p>
     * 为什么不用“先查后改”：并发重复释放（用户取消 + 超时消息并发）时，
     * 只有一条 UPDATE 能影响 1 行，另一条影响 0 行直接返回——天然幂等，不会重复回补库存。
     */
    @Update("UPDATE tb_stock_reservation SET status = 2, update_time = NOW() " +
            "WHERE order_id = #{orderId} AND status = 1")
    int markReleased(@Param("orderId") Long orderId);
}
