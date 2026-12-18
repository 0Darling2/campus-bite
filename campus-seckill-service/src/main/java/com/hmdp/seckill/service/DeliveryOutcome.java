package com.hmdp.seckill.service;

/**
 * 秒杀落单消息的投递判定结果。
 * <ul>
 *   <li>{@link #DELIVERED}：broker Confirm ack 且未发生 Return，消息确定进入队列；</li>
 *   <li>{@link #FAILED}：发送前失败（无连接/故障注入/序列化异常）或 broker 明确 nack/Return，
 *       消息确定没有进入队列，可以立即回滚 Redis 预扣；</li>
 *   <li>{@link #UNKNOWN}：等待 Confirm 超时或等待线程被中断，broker 可能已经接收消息，
 *       不能立即回滚，否则消息随后被消费会落下订单而 Redis 已回补，造成超卖/重复抢；
 *       必须登记待对账，由定时任务按 orderId 向 order-service 确认后决定保留还是回补。</li>
 * </ul>
 */
public enum DeliveryOutcome {
    DELIVERED,
    FAILED,
    UNKNOWN
}
