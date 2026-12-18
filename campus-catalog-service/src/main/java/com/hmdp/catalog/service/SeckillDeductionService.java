package com.hmdp.catalog.service;

import com.hmdp.catalog.dto.SeckillDeductRequest;
import com.hmdp.catalog.entity.SeckillDeduction;
import com.hmdp.catalog.mapper.SeckillDeductionMapper;
import com.hmdp.catalog.mapper.SeckillVoucherMapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.tenant.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 秒杀 DB 库存扣减（D4 三服务链路最后一环，§3.6.3）。
 * <p>
 * 上游：order-service 在秒杀订单落库事务提交后发布 catalog.seckill.deduct（MQ；发送失败降级内部 HTTP）。
 * 本服务在本地事务内完成两件事：
 * <ol>
 *   <li>插入 tb_seckill_deduction(order_id, voucher_id) —— order_id 主键幂等，重复消息直接返回“已处理”；</li>
 *   <li>条件 UPDATE tb_seckill_voucher SET stock=stock-1 WHERE voucher_id=? AND stock&gt;0 —— 影响行数必须为 1。</li>
 * </ol>
 * 如果 DB 库存已经为 0（Redis 与 DB 漂移）：抛业务拒绝异常让整个事务回滚（不留下扣减记录），
 * 向调用方返回 fail，由 MQ 监听器 nack 进死信队列重试/告警，绝不落“无库存但已扣减”的脏数据。
 */
@Slf4j
@Service
public class SeckillDeductionService {

    private final SeckillDeductionMapper deductionMapper;
    private final SeckillVoucherMapper seckillVoucherMapper;
    private final TransactionTemplate transactionTemplate;

    public SeckillDeductionService(SeckillDeductionMapper deductionMapper,
                                   SeckillVoucherMapper seckillVoucherMapper,
                                   PlatformTransactionManager transactionManager) {
        this.deductionMapper = deductionMapper;
        this.seckillVoucherMapper = seckillVoucherMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * 幂等扣减 DB 库存。
     *
     * @return Result.ok(true) 表示本次真正扣减成功；Result.ok(false) 表示重复消息已处理过；
     *         Result.fail(...) 表示 DB 库存不足（Redis 与 DB 漂移）或参数错误，调用方应告警/重试
     */
    public Result<Boolean> deduct(SeckillDeductRequest request) {
        if (request == null || request.getOrderId() == null || request.getVoucherId() == null) {
            return Result.fail("秒杀扣减参数不完整");
        }
        return deduct(request.getOrderId(), request.getVoucherId());
    }

    public Result<Boolean> deduct(Long orderId, Long voucherId) {
        if (orderId == null || voucherId == null) {
            return Result.fail("秒杀扣减参数不完整");
        }
        try {
            Boolean processed = TenantContext.runAsPlatform(
                    () -> transactionTemplate.execute(status -> doDeduct(orderId, voucherId)));
            return Result.ok(Boolean.TRUE.equals(processed));
        } catch (DeductRejectedException e) {
            // 业务拒绝：事务已回滚（扣减记录不会保留），返回 fail 让 MQ 监听器 nack 到死信队列/告警
            log.error("秒杀 DB 库存扣减被拒绝 orderId={} voucherId={}: {}", orderId, voucherId, e.getMessage());
            return Result.fail(e.getMessage());
        } catch (DuplicateKeyException e) {
            // 极小概率并发重复：另一个消费者先插入了 tb_seckill_deduction，这里按幂等成功处理
            log.info("秒杀扣减并发重复，按幂等跳过 orderId={}", orderId);
            return Result.ok(false);
        }
    }

    /** 事务体：先幂等检查，再写扣减记录，最后条件扣库存；库存不足抛异常回滚。 */
    private boolean doDeduct(Long orderId, Long voucherId) {
        SeckillDeduction existing = deductionMapper.selectById(orderId);
        if (existing != null) {
            log.info("秒杀扣减幂等命中，跳过重复消息 orderId={} voucherId={}", orderId, existing.getVoucherId());
            return false;
        }
        SeckillDeduction deduction = new SeckillDeduction();
        deduction.setOrderId(orderId);
        deduction.setVoucherId(voucherId);
        deductionMapper.insert(deduction);

        int rows = seckillVoucherMapper.deductStock(voucherId);
        if (rows != 1) {
            // 库存 <= 0 或活动不存在：Redis 预扣与 DB 库存出现漂移，回滚扣减记录并告警
            throw new DeductRejectedException("秒杀 DB 库存不足或活动不存在：voucherId=" + voucherId);
        }
        log.info("秒杀 DB 库存扣减成功 orderId={} voucherId={}", orderId, voucherId);
        return true;
    }

    /** 内部异常：确定性业务拒绝（库存不足/活动不存在），用于触发事务回滚。 */
    private static final class DeductRejectedException extends RuntimeException {
        private DeductRejectedException(String message) {
            super(message);
        }
    }
}
