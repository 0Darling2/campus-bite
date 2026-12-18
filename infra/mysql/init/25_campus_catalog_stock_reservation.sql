-- Phase D3：catalog-service 新增普通订单库存预占记录表（§4.5）
-- 说明：
--   1) 归属 campus_catalog schema，只有 catalog-service 读写；
--   2) order_id 是 order-service 生成的订单号，也是跨服务幂等键（主键保证同一订单只预占一次）；
--   3) status: 1=RESERVED（已预占，库存已扣） 2=RELEASED（已释放，库存已回补）；
--   4) 带 shop_id，属于租户表，catalog-service 的 MybatisConfig.TENANT_TABLES 已加入 tb_stock_reservation。
USE campus_catalog;

CREATE TABLE IF NOT EXISTS tb_stock_reservation (
  order_id      BIGINT       NOT NULL COMMENT '订单号（order-service 生成，幂等键）',
  shop_id       BIGINT       NOT NULL COMMENT '档口/租户ID',
  user_id       BIGINT       NOT NULL COMMENT '下单学生ID（仅快照记录，不参与鉴权）',
  status        TINYINT      NOT NULL COMMENT '1 RESERVED 已预占 2 RELEASED 已释放',
  amount        BIGINT       NOT NULL COMMENT '服务端按快照计算的总额(分)',
  items_json    JSON         NOT NULL COMMENT '菜品快照数组 [{dishId,dishName,price,quantity,subtotal}]',
  create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (order_id),
  KEY idx_shop_status (shop_id, status),
  KEY idx_create_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='普通单库存预占(租户表)';
