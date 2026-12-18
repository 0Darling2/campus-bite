-- Phase D3：order-service 订单域表结构（§4.2）
-- 说明：
--   1) 归属 campus_order schema，只有 order-service 读写；
--   2) tb_order / tb_order_item 都带 shop_id，是租户表（MyBatis-Plus 租户插件按 shop_id 自动过滤）；
--   3) channel: 1=普通点餐 2=秒杀（秒杀落单在 D4 接入，本阶段表结构先统一）；
--   4) status: 0=CREATING 库存确认中(内部中间态，不对外展示)
--             10=待接单 20=备餐中 30=已完成 40=已取消；
--   5) uk_user_idem(user_id, idempotency_key) 是普通下单的幂等唯一键：
--      MySQL 唯一索引允许多个 NULL，所以秒杀单（idempotency_key=NULL）不受影响。
USE campus_order;

CREATE TABLE IF NOT EXISTS tb_order (
  id              BIGINT       NOT NULL COMMENT '订单号（RedisIdWorker 生成，与秒杀一致）',
  user_id         BIGINT       NOT NULL COMMENT '下单学生ID',
  shop_id         BIGINT       NOT NULL COMMENT '档口/租户ID',
  channel         TINYINT      NOT NULL COMMENT '1普通点餐 2秒杀',
  status          TINYINT      NOT NULL COMMENT '0库存确认中 10待接单 20备餐中 30已完成 40已取消',
  amount          BIGINT       NOT NULL COMMENT '订单总额(分)',
  idempotency_key VARCHAR(64)  NULL     COMMENT '客户端幂等键（仅普通点餐使用）',
  remark          VARCHAR(255) NULL,
  cancel_reason   VARCHAR(255) NULL     COMMENT '取消/拒单/下单失败原因（审计用）',
  create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_idem (user_id, idempotency_key),
  KEY idx_shop_status (shop_id, status),
  KEY idx_user_time (user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='统一订单头(租户表)';

CREATE TABLE IF NOT EXISTS tb_order_item (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  order_id      BIGINT       NOT NULL,
  shop_id       BIGINT       NOT NULL COMMENT '冗余租户列，供单表租户插件过滤',
  dish_id       BIGINT       NULL     COMMENT '普通点餐菜品ID；秒杀单可为空',
  voucher_id    BIGINT       NULL     COMMENT '秒杀套餐ID（channel=2 时有值）',
  dish_name     VARCHAR(128) NOT NULL COMMENT '下单时名称快照',
  price         BIGINT       NOT NULL COMMENT '下单时单价快照(分)',
  quantity      INT          NOT NULL DEFAULT 1,
  subtotal      BIGINT       NOT NULL COMMENT 'price*quantity',
  PRIMARY KEY (id),
  KEY idx_order (order_id),
  KEY idx_shop (shop_id),
  KEY idx_dish (dish_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单明细(租户表)';
