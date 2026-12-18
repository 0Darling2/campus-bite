package com.hmdp.agent;

import com.hmdp.agent.ApprovalToken.Claims;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 审批闭环服务：不可逆操作（秒杀下单）的人工确认闸门。
 *
 * 流程：模型建 pending 单 → 人工批准签发一次性令牌 → 前端带令牌执行 →
 *       条件 UPDATE 原子核销，保证同一令牌只能用一次（防并发双花）。
 * 令牌不进入模型上下文，模型无权直接批准。
 */
@Slf4j
@Service
public class ApprovalService {

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Resource
    private ApprovalToken approvalToken;

    /** 建审批单（模型可调用，可逆，无副作用） */
    public long create(Long userId, Long mealId) {
        String digest = ApprovalToken.sha256(userId + "|" + mealId);
        jdbcTemplate.update(
                "INSERT INTO agent_approval(user_id, tool, meal_id, args_digest, status) VALUES(?,?,?,?,'pending')",
                userId, "seckill_meal", mealId, digest);
        Long id = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        return id == null ? 0L : id;
    }

    /** 人工批准：校验审批密钥后签发一次性令牌 */
    public Map<String, Object> approve(long approvalId, String approvalKey, String configuredKey) {
        if (configuredKey == null || !constantEquals(configuredKey, approvalKey)) {
            throw new IllegalArgumentException("审批密钥错误");
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT args_digest, status FROM agent_approval WHERE id=?", approvalId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("审批单不存在");
        }
        Map<String, Object> row = rows.get(0);
        if (!"pending".equals(row.get("status"))) {
            throw new IllegalArgumentException("审批单状态不是待审批");
        }
        // 解析参数：args_digest = SHA256(userId|mealId)，反查 stored id 由调用方保证
        Map<String, Object> ids = jdbcTemplate.queryForMap(
                "SELECT user_id, meal_id FROM agent_approval WHERE id=?", approvalId);
        long userId = ((Number) ids.get("user_id")).longValue();
        long mealId = ((Number) ids.get("meal_id")).longValue();
        String digest = ApprovalToken.sha256(userId + "|" + mealId);
        if (!digest.equals(row.get("args_digest"))) {
            throw new IllegalArgumentException("审批参数摘要不匹配");
        }
        // 条件更新：仅 pending 可被批准，防止并发重复批准
        int updated = jdbcTemplate.update(
                "UPDATE agent_approval SET status='approved' WHERE id=? AND status='pending'", approvalId);
        if (updated != 1) {
            throw new IllegalArgumentException("审批单已被处理");
        }
        String token = approvalToken.issue(approvalId, userId, mealId);
        String tokenHash = ApprovalToken.sha256(token);
        // 令牌明文只在创建响应返回一次，DB 只存哈希
        jdbcTemplate.update(
                "UPDATE agent_approval SET token_hash=?, expires_at=DATE_ADD(NOW(), INTERVAL 300 SECOND) WHERE id=?",
                tokenHash, approvalId);
        Map<String, Object> result = new HashMap<>();
        result.put("approvalId", approvalId);
        result.put("approvalToken", token);
        result.put("expiresInSeconds", 300);
        return result;
    }

    /** 驳回 */
    public void reject(long approvalId, String approvalKey, String configuredKey) {
        if (configuredKey == null || !constantEquals(configuredKey, approvalKey)) {
            throw new IllegalArgumentException("审批密钥错误");
        }
        int updated = jdbcTemplate.update(
                "UPDATE agent_approval SET status='rejected' WHERE id=? AND status='pending'", approvalId);
        if (updated != 1) {
            throw new IllegalArgumentException("审批单不存在或已处理");
        }
    }

    /**
     * 核销令牌（执行秒杀前调用）：验签 + 身份/参数绑定校验 + 原子状态核销。
     * 条件 UPDATE 保证并发下同一令牌只有一次能成功。
     */
    public void consume(String token, long userId, long mealId) {
        Claims claims = approvalToken.verify(token);
        if (claims.userId != userId || claims.mealId != mealId) {
            throw new IllegalArgumentException("审批令牌与当前用户或套餐不匹配");
        }
        String tokenHash = ApprovalToken.sha256(token);
        // 原子核销：状态 approved + 令牌哈希匹配 + 未使用，三者同时满足才更新
        int updated = jdbcTemplate.update(
                "UPDATE agent_approval SET status='used', used_at=NOW() " +
                "WHERE id=? AND status='approved' AND token_hash=? AND used_at IS NULL AND expires_at>NOW()",
                claims.approvalId, tokenHash);
        if (updated != 1) {
            throw new IllegalArgumentException("审批令牌无效、已使用或已过期");
        }
    }

    /** 审批列表（portal 审批卡片用） */
    public List<Map<String, Object>> list(String status) {
        if (status == null || status.isEmpty()) {
            return jdbcTemplate.queryForList(
                    "SELECT id, user_id, meal_id, status, created_at FROM agent_approval ORDER BY id DESC LIMIT 50");
        }
        return jdbcTemplate.queryForList(
                "SELECT id, user_id, meal_id, status, created_at FROM agent_approval WHERE status=? ORDER BY id DESC LIMIT 50",
                status);
    }

    /** 查询审批单状态 */
    public Map<String, Object> get(long approvalId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, user_id, meal_id, status, created_at, used_at FROM agent_approval WHERE id=?", approvalId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 常数时间字符串比较，防时序侧信道 */
    private boolean constantEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return java.security.MessageDigest.isEqual(
                a.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
