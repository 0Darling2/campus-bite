package com.hmdp.order.scheduler;

import com.hmdp.order.service.OrderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 订单兜底定时任务（§8B.3 + §3.6.2 最小对账）：
 * <ol>
 *   <li>超时扫描：定期把超过 timeout-seconds 仍为 status=10 的普通单条件更新为 40 并释放库存，
 *       兜底 MQ 延迟消息丢失或本机未启用 RabbitMQ 的情况；</li>
 *   <li>对账扫描：处理超过 reconcile-seconds 仍为 status=0 的临时订单
 *       （查询 catalog 预占记录：已预占则补全订单，未预占则取消）。</li>
 * </ol>
 * 两个任务内部都通过 TenantContext.runAsPlatform 执行（没有 HTTP 请求上下文）。
 * 间隔与阈值都做成配置项，验收脚本可以调成秒级来验证 D1–D4。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "campus.order.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class OrderMaintenanceScheduler {

    private final OrderService orderService;

    public OrderMaintenanceScheduler(OrderService orderService) {
        this.orderService = orderService;
    }

    /** 超时取消扫描（fixedDelay：上一轮结束后再等指定毫秒，避免任务堆积）。 */
    @Scheduled(fixedDelayString = "${campus.order.timeout-scan-ms:5000}")
    public void scanTimeoutOrders() {
        try {
            int n = orderService.timeoutScan();
            if (n > 0) {
                log.info("超时扫描本轮取消订单数={}", n);
            }
        } catch (Exception e) {
            log.error("超时扫描任务异常", e);
        }
    }

    /** status=0 临时订单对账（默认每 5 秒扫一次，只处理超过 reconcile-seconds 的订单）。 */
    @Scheduled(fixedDelayString = "${campus.order.reconcile-scan-ms:5000}")
    public void scanCreatingOrders() {
        try {
            int n = orderService.reconcileScan();
            if (n > 0) {
                log.warn("对账扫描本轮处理 status=0 订单数={}", n);
            }
        } catch (Exception e) {
            log.error("对账扫描任务异常", e);
        }
    }
}
