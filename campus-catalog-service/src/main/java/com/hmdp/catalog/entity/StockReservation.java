package com.hmdp.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.hmdp.catalog.dto.StockReserveItemSnapshot;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 普通订单库存预占记录（表 tb_stock_reservation，campus_catalog schema，租户表）。
 * <p>
 * 这是 order-service 与 catalog-service 之间库存 Saga 的“幂等键 + 状态机”：
 * <ul>
 *   <li>order_id 是主键，同时是跨服务业务幂等键：同一订单重复调用预占只会生效一次；</li>
 *   <li>status=1 RESERVED：库存已扣减，订单等待接单/取消；</li>
 *   <li>status=2 RELEASED：订单已取消/拒单/超时，库存已回补；</li>
 *   <li>items_json 保存下单那一刻的菜品名称/单价/数量快照，金额全部由 catalog 按数据库价计算，
 *       不信任客户端传的价格。</li>
 * </ul>
 */
@Data
@TableName("tb_stock_reservation")
public class StockReservation implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final int STATUS_RESERVED = 1;
    public static final int STATUS_RELEASED = 2;

    /** 订单号（order-service 生成，幂等键；非自增，必须 INPUT） */
    @TableId(value = "order_id", type = IdType.INPUT)
    private Long orderId;

    /** 档口 ID（租户列，同时便于按档口统计/排查） */
    private Long shopId;

    /** 下单学生 ID（仅快照记录） */
    private Long userId;

    /** 1 RESERVED 2 RELEASED */
    private Integer status;

    /** 服务端计算的总金额（分） */
    private Long amount;

    /** 菜品快照 JSON 数组（持久化列；响应里不直接暴露 JSON 字符串，改用下面解析好的 items） */
    @JsonIgnore
    private String itemsJson;

    /** 非表字段：getReservation 查询时把 itemsJson 解析成明细数组返回，供 order-service 对账补全订单明细 */
    @TableField(exist = false)
    private List<StockReserveItemSnapshot> items;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
