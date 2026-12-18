package com.hmdp.agent;

import com.hmdp.dto.Result;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.Map;

/**
 * 人工审批端点。审批人用环境变量密钥模拟「人工确认」（本期不引入 RBAC，边界如实写明）。
 * 令牌明文只在这里签发一次并返回给 portal，不进入大模型上下文。
 */
@RestController
@RequestMapping("/api/agent/approvals")
public class ApprovalController {

    @Resource
    private ApprovalService approvalService;

    @Value("${hmdp.agent.approval.key}")
    private String approvalKey;

    /** 人工批准 → 签发一次性令牌 */
    @PostMapping("/{id}/approve")
    public Result approve(@PathVariable long id,
                          @RequestHeader(value = "X-Approval-Key", required = false) String key) {
        try {
            return Result.ok(approvalService.approve(id, key, approvalKey));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    /** 驳回 */
    @PostMapping("/{id}/reject")
    public Result reject(@PathVariable long id,
                         @RequestHeader(value = "X-Approval-Key", required = false) String key) {
        try {
            approvalService.reject(id, key, approvalKey);
            return Result.ok();
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    /** 审批列表 */
    @GetMapping
    public Result list(@RequestParam(value = "status", required = false) String status) {
        return Result.ok(approvalService.list(status));
    }

    /** 审批详情 */
    @GetMapping("/{id}")
    public Result get(@PathVariable long id) {
        Map<String, Object> detail = approvalService.get(id);
        return detail == null ? Result.fail("审批单不存在") : Result.ok(detail);
    }
}
