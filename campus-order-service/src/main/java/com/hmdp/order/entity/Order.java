package com.hmdp.order.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 统一订单头（表 tb_order，campus_order schema，租户表）。
 * <p>
 * 状态常量与状态机（§4.3）：
 * <pre>
 * 0 CREATING（库存确认中，内部中间态，不对外展示）
 *   --预占成功+回填--> 10 待接单
 *   --预占失败/对账--> 40 已取消（或删除临时单）
 * 10 --商家接单--> 20 备餐中 --商家完成--> 30 已完成
 * 10 --学生取消/商家拒单/超时--> 40 已取消（异步释放库存）
 * </pre>
 * 订单号不是数据库自增，而是 RedisIdWorker 生成（幂等键、全局唯一），因此 @TableId 类型为 INPUT。
 */
@Data
@TableName("tb_order")
public class Order implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final int STATUS_CREATING = 0;
    public static final int STATUS_WAITING_ACCEPT = 10;
    public static final int STATUS_PREPARING = 20;
    public static final int STATUS_COMPLETED = 30;
    public static final int STATUS_CANCELLED = 40;

    public static final int CHANNEL_NORMAL = 1;
    public static final int CHANNEL_SECKILL = 2;

    /** 订单号（RedisIdWorker 生成） */
    @TableId(value = "id", type = IdType.INPUT)
    private Long id;

    /** 下单学生 ID（身份来自网关 UserHolder，绝不接受请求体传入） */
    private Long userId;

    /** 档口 ID（租户列；一单一个档口） */
    private Long shopId;

    /** 1 普通点餐 2 秒杀 */
    private Integer channel;

    /** 0/10/20/30/40 */
    private Integer status;

    /** 订单总额（分），由 catalog 预占快照计算后回填 */
    private Long amount;

    /** 客户端幂等键（仅普通点餐；与 user_id 组成唯一索引 uk_user_idem） */
    private String idempotencyKey;

    private String remark;

    /** 取消/拒单/下单失败原因（审计用） */
    private String cancelReason;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
