-- 校园点餐平台 · AI 助手「不可逆操作」审批表
-- 秒杀下单属于不可逆操作：模型只能建审批单，人工批准后才签发一次性令牌
-- 在 campus_db 执行
USE campus_db;
CREATE TABLE IF NOT EXISTS agent_approval (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id      BIGINT       NOT NULL COMMENT '申请学生，来自 UserHolder，不接受请求体自报',
  tool         VARCHAR(64)  NOT NULL COMMENT '工具名，如 seckill_meal',
  meal_id      BIGINT       NOT NULL COMMENT '套餐id',
  args_digest  CHAR(64)     NOT NULL COMMENT 'SHA256(userId|mealId)，绑定审批参数',
  status       VARCHAR(16)  NOT NULL DEFAULT 'pending' COMMENT 'pending/approved/used/rejected',
  token_hash   CHAR(64)     NULL COMMENT '一次性令牌的 SHA256，不存明文',
  expires_at   DATETIME     NULL,
  used_at      DATETIME     NULL,
  created_at   DATETIME     NOT NULL DEFAULT NOW(),
  INDEX idx_status (status),
  INDEX idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI助手审批单';
