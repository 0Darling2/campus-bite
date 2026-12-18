-- Phase D4：秒杀 DB 库存扣减幂等记录（归属 campus_catalog / catalog-service）
-- 设计依据：docs/改造设计方案.md §4.5 / §3.6.3
-- 作用：order-service 消费秒杀落单消息后，通过 MQ/内部 HTTP 通知 catalog 扣减 tb_seckill_voucher.stock；
--       order_id 主键作为跨服务业务幂等键，重复消息（MQ 重投/Confirm 重试）在这里先去重，保证 DB 库存只扣一次。
USE campus_catalog;

CREATE TABLE IF NOT EXISTS tb_seckill_deduction (
  order_id      BIGINT       NOT NULL COMMENT '订单号（order-service 生成，幂等键）',
  voucher_id    BIGINT       NOT NULL COMMENT '秒杀活动ID（tb_seckill_voucher.voucher_id）',
  create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '扣减记录创建时间',
  PRIMARY KEY (order_id),
  KEY idx_voucher (voucher_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀DB库存扣减幂等记录';
