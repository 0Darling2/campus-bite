package com.hmdp.seckill.controller;

import com.hmdp.common.api.Result;
import com.hmdp.seckill.service.SeckillFaultSwitch;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 秒杀验收用内部故障注入端点（S3：模拟 MQ 发送失败）。
 * <p>
 * 仅当 campus.seckill.test-endpoint-enabled=true（环境变量 CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED=true）时注册；
 * 路径在 /internal/** 下：网关对外一律 404，直连服务必须带正确的 X-Internal-Token（InternalTokenInterceptor 校验）。
 * 生产环境保持默认关闭即可彻底不存在该端点。
 */
@RestController
@RequestMapping("/internal/seckill/test")
@ConditionalOnProperty(name = "campus.seckill.test-endpoint-enabled", havingValue = "true")
public class InternalSeckillTestController {

    private final SeckillFaultSwitch faultSwitch;

    public InternalSeckillTestController(SeckillFaultSwitch faultSwitch) {
        this.faultSwitch = faultSwitch;
    }

    /** 打开/关闭“模拟 MQ 发送失败”开关：body={"sendFailure": true|false} */
    @PostMapping("/fault-injection")
    public Result<Map<String, Object>> setFaultInjection(@RequestBody(required = false) Map<String, Object> body) {
        Object raw = body == null ? null : body.get("sendFailure");
        boolean enabled = raw != null && Boolean.parseBoolean(String.valueOf(raw));
        faultSwitch.setSendFailureEnabled(enabled);
        Map<String, Object> data = new HashMap<>();
        data.put("sendFailure", faultSwitch.isSendFailureEnabled());
        return Result.ok(data);
    }

    /** 查询当前故障注入开关状态（验收脚本复位/排查用） */
    @GetMapping("/fault-injection")
    public Result<Map<String, Object>> getFaultInjection() {
        Map<String, Object> data = new HashMap<>();
        data.put("sendFailure", faultSwitch.isSendFailureEnabled());
        return Result.ok(data);
    }
}
