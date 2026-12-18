package com.hmdp.agent;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 一次性审批令牌：payload = approvalId|userId|voucherId|exp
 * 结构 = base64url(payload).base64url(HMAC-SHA256(payload, key))
 * 令牌不进入模型上下文，只在 portal 批准后被前端直接持有并用于执行秒杀。
 */
@Component
public class ApprovalToken {

    @Value("${hmdp.agent.approval.key:dev-approval-key-change-me}")
    private String key;

    @Value("${hmdp.agent.approval.ttl-seconds:300}")
    private long ttlSeconds;

    public static class Claims {
        public final long approvalId;
        public final long userId;
        public final long mealId;
        public final long exp;

        Claims(long approvalId, long userId, long mealId, long exp) {
            this.approvalId = approvalId;
            this.userId = userId;
            this.mealId = mealId;
            this.exp = exp;
        }
    }

    public String issue(long approvalId, long userId, long mealId) {
        long exp = System.currentTimeMillis() / 1000 + ttlSeconds;
        String payload = approvalId + "|" + userId + "|" + mealId + "|" + exp;
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        return b64(data) + "." + b64(hmac(data));
    }

    /** 验签 + 过期校验，失败抛异常，绝不放行 */
    public Claims verify(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("缺少审批令牌");
        }
        String[] parts = token.split("\\.", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException("审批令牌格式非法");
        }
        byte[] payloadBytes;
        byte[] providedSig;
        try {
            payloadBytes = Base64.getUrlDecoder().decode(parts[0]);
            providedSig = Base64.getUrlDecoder().decode(parts[1]);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("审批令牌编码非法");
        }
        byte[] expectedSig = hmac(payloadBytes);
        // 常数时间比较，防时序侧信道
        if (!MessageDigest.isEqual(expectedSig, providedSig)) {
            throw new IllegalArgumentException("审批令牌签名不匹配");
        }
        String payload = new String(payloadBytes, StandardCharsets.UTF_8);
        String[] f = payload.split("\\|", -1);
        if (f.length != 4) {
            throw new IllegalArgumentException("审批令牌载荷非法");
        }
        try {
            long exp = Long.parseLong(f[3]);
            if (System.currentTimeMillis() / 1000 > exp) {
                throw new IllegalArgumentException("审批令牌已过期");
            }
            return new Claims(Long.parseLong(f[0]), Long.parseLong(f[1]), Long.parseLong(f[2]), exp);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("审批令牌载荷非法");
        }
    }

    /** 令牌落库只存哈希，不存明文 */
    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private byte[] hmac(byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 初始化失败", e);
        }
    }

    private static String b64(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }
}
