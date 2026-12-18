package com.hmdp.seckill.service;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 秒杀验收故障注入开关（S3：模拟 MQ 发送失败）。
 * <p>
 * 仅在测试环境通过内部接口（/internal/seckill/test/fault-injection，需 X-Internal-Token）临时打开，
 * 打开后 SeckillMessagePublisher 在发送前直接返回失败，触发“业务失败 + Redis 补偿”分支。
 * 生产部署可设 CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED=false 关闭测试端点（默认即关闭）。
 */
@Component
public class SeckillFaultSwitch {

    private final AtomicBoolean sendFailureEnabled = new AtomicBoolean(false);

    public boolean isSendFailureEnabled() {
        return sendFailureEnabled.get();
    }

    public void setSendFailureEnabled(boolean enabled) {
        sendFailureEnabled.set(enabled);
    }
}
