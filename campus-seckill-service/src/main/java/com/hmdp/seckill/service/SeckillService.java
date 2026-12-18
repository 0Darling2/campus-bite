package com.hmdp.seckill.service;

import cn.hutool.core.util.StrUtil;
import com.hmdp.common.api.Result;
import com.hmdp.seckill.client.SeckillMetaClient;
import com.hmdp.seckill.dto.SeckillOrderMessage;
import com.hmdp.seckill.dto.SeckillVoucherMeta;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 秒杀核心业务（Phase D4，§3.6.3 seckill-service 一侧）。
 * <p>
 * 处理流程：
 * <ol>
 *   <li>读取活动元数据（短 TTL 缓存 / catalog 内部接口），校验存在、上架、时间窗；</li>
 *   <li>RedisIdWorker 生成 orderId（整条链路的幂等键）；</li>
 *   <li>执行 seckill.lua 原子完成：库存检查 → 一人一单检查 → 扣 Redis 库存 → 记录下单用户（不再 xadd stream）；</li>
 *       返回 -1 表示库存 key 未预热，则用 DB 元数据 setIfAbsent 懒预热后重试一次（不覆盖实时库存）；</li>
 *   <li>发送 RabbitMQ 秒杀落单消息并等待 Publisher Confirm/Return，按三种结果处理：
 *       ① DELIVERED：投递成功，同步返回 orderId；
 *       ② FAILED（发送前异常/故障注入或 broker 明确 nack/Return）：执行补偿 Lua 原子恢复 Redis 库存并移除下单用户
 *          （幂等标记防重复恢复）→ 返回“系统繁忙，请稍后重试”；
 *       ③ UNKNOWN（等待 Confirm 超时/线程中断）：消息可能已入队，不能立即回补 Redis，否则消息随后被消费会落下订单
 *          而 Redis 库存已回补造成超卖；因此保留预扣、写待对账记录 seckill:pending:{orderId}（TTL 30 分钟）并返回 orderId，
 *          由定时任务 SeckillPendingReconciler 按 orderId 向 order-service 查询：订单已存在则清记录，确认不存在才回补；</li>
 *   <li>订单由 order-service 异步落 tb_order(channel=2)，前端查 /campus/orders/my 确认。</li>
 * </ol>
 * 边界：Redis 预扣成功且 broker 已 ack 之后、order-service 落库前进程崩溃等极端情况不在本服务可补偿范围，
 * 由 order-service 的 MQ 重试/死信与后续对账处理；不宣称强一致。
 */
@Slf4j
@Service
public class SeckillService {

    public static final String STOCK_KEY_PREFIX = "seckill:stock:";
    public static final String ORDER_KEY_PREFIX = "seckill:order:";
    public static final String COMPENSATED_KEY_PREFIX = "seckill:compensated:";
    /** 投递结果未知时的待对账记录：key=seckill:pending:{orderId}，value=voucherId:userId:createdAtMillis */
    public static final String PENDING_KEY_PREFIX = "seckill:pending:";

    /** 秒杀预检脚本（classpath:lua/seckill.lua，启动时加载一次） */
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT = loadScript("lua/seckill.lua");
    /** 发送失败补偿脚本（classpath:lua/seckill_compensate.lua） */
    private static final DefaultRedisScript<Long> COMPENSATE_SCRIPT = loadScript("lua/seckill_compensate.lua");

    private final StringRedisTemplate stringRedisTemplate;
    private final RedisIdWorker idWorker;
    private final SeckillMetaService metaService;
    private final SeckillMetaClient metaClient;
    private final SeckillMessagePublisher messagePublisher;

    @Value("${campus.seckill.compensate-marker-ttl-seconds:604800}")
    private long compensateMarkerTtlSeconds;

    /** 待对账记录 TTL（秒），默认 30 分钟；超出仍未能确认的记录应人工排查，不再自动无限重试 */
    @Value("${campus.seckill.pending-ttl-seconds:1800}")
    private long pendingTtlSeconds = 1800L;

    public SeckillService(StringRedisTemplate stringRedisTemplate, RedisIdWorker idWorker,
                          SeckillMetaService metaService, SeckillMetaClient metaClient,
                          SeckillMessagePublisher messagePublisher) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.idWorker = idWorker;
        this.metaService = metaService;
        this.metaClient = metaClient;
        this.messagePublisher = messagePublisher;
    }

    /**
     * 启动预热：调 catalog 列出全部秒杀活动，把 DB 库存用 setIfAbsent 写入 seckill:stock:{id}。
     * 只在 key 不存在时写入，避免服务重启覆盖 Redis 中已经被扣减的实时库存。
     * catalog 暂时不可用时仅记录 WARN，首次秒杀请求会触发懒预热兜底。
     */
    public void preheat() {
        try {
            List<SeckillVoucherMeta> list = metaClient.listVouchers();
            int loaded = 0;
            int total = 0;
            if (list != null) {
                for (SeckillVoucherMeta meta : list) {
                    if (meta == null || meta.getVoucherId() == null || meta.getStock() == null) {
                        continue;
                    }
                    total++;
                    Boolean set = stringRedisTemplate.opsForValue()
                            .setIfAbsent(STOCK_KEY_PREFIX + meta.getVoucherId(), String.valueOf(meta.getStock()));
                    if (Boolean.TRUE.equals(set)) {
                        loaded++;
                    }
                }
            }
            log.info("秒杀库存预热完成：共 {} 个活动，实际写入 {} 个（已存在的不覆盖）", total, loaded);
        } catch (Exception e) {
            log.warn("秒杀库存预热失败（首次请求会懒预热兜底）: {}", e.toString());
        }
    }

    /**
     * 秒杀入口（POST /voucher-order/seckill/{voucherId}）。
     * userId 由控制器从 UserHolder 取（网关注入），不接受请求参数传入。
     */
    public Result<Long> seckill(Long voucherId, Long userId) {
        if (voucherId == null || userId == null) {
            return Result.fail("参数错误");
        }
        // 1) 活动元数据 + 时间窗校验
        SeckillVoucherMeta meta;
        try {
            meta = metaService.getMeta(voucherId);
        } catch (SeckillMetaClient.CatalogUnavailableException e) {
            log.warn("获取秒杀活动元数据失败 voucherId={}: {}", voucherId, e.getMessage());
            return Result.fail("服务暂时不可用，请稍后重试");
        }
        if (meta == null) {
            return Result.fail("优惠券不存在");
        }
        if (meta.getStatus() != null && meta.getStatus() != 1) {
            return Result.fail("套餐已下架");
        }
        LocalDateTime now = LocalDateTime.now();
        if (meta.getBeginTime() != null && now.isBefore(meta.getBeginTime())) {
            return Result.fail("秒杀尚未开始");
        }
        if (meta.getEndTime() != null && now.isAfter(meta.getEndTime())) {
            return Result.fail("秒杀已结束");
        }

        // 2) 生成全局唯一订单号（orderId 是 tb_order / tb_seckill_deduction 的幂等键）
        long orderId = idWorker.nextId("order");

        // 3) Lua 原子预检 + 扣减（一次脚本调用内完成库存判断/一人一单/扣库存/记录用户）
        Long r = executeSeckillScript(voucherId, userId);
        if (r != null && r == -1L) {
            // 库存 key 未预热（例如服务启动时 catalog 尚未就绪/新上架活动）：按 DB 库存懒预热后重试一次
            if (ensureStockKey(meta)) {
                r = executeSeckillScript(voucherId, userId);
            }
        }
        int code = r == null ? -1 : r.intValue();
        if (code != 0) {
            if (code == 1) {
                return Result.fail("库存不足");
            }
            if (code == 2) {
                return Result.fail("不能重复下单");
            }
            return Result.fail("秒杀失败");
        }

        // 4) 发送 RabbitMQ 落单消息，并等待 Publisher Confirm/Return 结果
        SeckillOrderMessage message = new SeckillOrderMessage();
        message.setOrderId(orderId);
        message.setUserId(userId);
        message.setVoucherId(voucherId);
        message.setShopId(meta.getShopId());
        message.setTitle(meta.getTitle());
        message.setPrice(meta.getPrice());

        DeliveryOutcome outcome;
        try {
            outcome = messagePublisher.publish(message);
        } catch (Exception e) {
            // 发布器自身的未预期异常无法判断消息是否已发出：按“结果未知”走对账，而不是立即回滚
            log.error("发布秒杀落单消息异常，投递结果未知 orderId={}", orderId, e);
            outcome = DeliveryOutcome.UNKNOWN;
        }
        if (outcome == null) {
            outcome = DeliveryOutcome.UNKNOWN;
        }
        if (outcome == DeliveryOutcome.FAILED) {
            // 明确失败（发送前异常/故障注入/broker nack/Return）：原子补偿 Redis（库存 +1、移除下单用户）
            compensateSeckill(voucherId, userId, orderId);
            return Result.fail("系统繁忙，请稍后重试");
        }
        if (outcome == DeliveryOutcome.UNKNOWN) {
            // Confirm 超时/线程中断：消息可能已入队，必须保留预扣并登记待对账，
            // 由 SeckillPendingReconciler 按 orderId 向 order-service 确认后再决定保留还是回补
            recordPending(voucherId, userId, orderId);
            log.warn("秒杀消息投递结果未知，已保留 Redis 预扣并登记待对账 voucherId={} userId={} orderId={}",
                    voucherId, userId, orderId);
            return Result.ok(orderId);
        }
        log.info("秒杀预扣成功并已投递消息 voucherId={} userId={} orderId={}", voucherId, userId, orderId);
        return Result.ok(orderId);
    }

    /**
     * 登记待对账记录：seckill:pending:{orderId} = voucherId:userId:createdAtMillis，TTL 默认 30 分钟。
     * 登记失败只记 ERROR（无法安全回滚：消息可能已投递），需人工按日志核对。
     */
    private void recordPending(Long voucherId, Long userId, Long orderId) {
        String key = PENDING_KEY_PREFIX + orderId;
        String value = voucherId + ":" + userId + ":" + System.currentTimeMillis();
        try {
            stringRedisTemplate.opsForValue().set(key, value, pendingTtlSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("登记秒杀待对账记录失败，需人工核对（Redis 已预扣但投递结果未知）orderId={} voucherId={} userId={}",
                    orderId, voucherId, userId, e);
        }
    }

    /**
     * 执行预扣脚本；返回 -1 库存 key 不存在，1 库存不足，2 重复下单，0 成功。
     */
    private Long executeSeckillScript(Long voucherId, Long userId) {
        return stringRedisTemplate.execute(SECKILL_SCRIPT, Collections.emptyList(),
                String.valueOf(voucherId), String.valueOf(userId));
    }

    /**
     * 懒预热库存 key：仅当 seckill:stock:{id} 不存在时写入 DB 库存（setIfAbsent），绝不覆盖已扣减的实时库存。
     */
    private boolean ensureStockKey(SeckillVoucherMeta meta) {
        if (meta == null || meta.getVoucherId() == null || meta.getStock() == null) {
            return false;
        }
        try {
            Boolean set = stringRedisTemplate.opsForValue()
                    .setIfAbsent(STOCK_KEY_PREFIX + meta.getVoucherId(), String.valueOf(meta.getStock()));
            log.info("秒杀库存懒预热 voucherId={} stock={} set={}", meta.getVoucherId(), meta.getStock(), set);
            return true;
        } catch (Exception e) {
            log.error("秒杀库存懒预热失败 voucherId={}: {}", meta.getVoucherId(), e.toString());
            return false;
        }
    }

    /**
     * 发送失败补偿：原子执行 Lua，恢复 Redis 库存 + 移除 seckill:order 中的下单用户 + 写入补偿幂等标记。
     * 幂等：同一 orderId 重复调用 compensation 只恢复一次（M2）。
     *
     * @return true 表示补偿成功或被幂等跳过（库存/集合已一致）
     */
    public boolean compensateSeckill(Long voucherId, Long userId, Long orderId) {
        if (voucherId == null || userId == null || orderId == null) {
            return false;
        }
        List<String> keys = Arrays.asList(
                STOCK_KEY_PREFIX + voucherId,
                ORDER_KEY_PREFIX + voucherId,
                COMPENSATED_KEY_PREFIX + orderId);
        try {
            Long result = stringRedisTemplate.execute(COMPENSATE_SCRIPT, keys,
                    String.valueOf(userId), String.valueOf(compensateMarkerTtlSeconds));
            if (result != null && result == 1L) {
                log.warn("秒杀发送失败补偿成功：Redis 库存已回补并移除下单用户 voucherId={} userId={} orderId={}",
                        voucherId, userId, orderId);
            } else {
                log.info("秒杀补偿幂等跳过（已补偿过或用户未占用名额） voucherId={} userId={} orderId={}",
                        voucherId, userId, orderId);
            }
            return true;
        } catch (Exception e) {
            log.error("秒杀发送失败补偿执行异常，需人工核对 voucherId={} userId={} orderId={}",
                    voucherId, userId, orderId, e);
            return false;
        }
    }

    private static DefaultRedisScript<Long> loadScript(String path) {
        try {
            ClassPathResource resource = new ClassPathResource(path);
            String text = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
            DefaultRedisScript<Long> script = new DefaultRedisScript<>();
            script.setScriptText(text);
            script.setResultType(Long.class);
            return script;
        } catch (Exception e) {
            throw new IllegalStateException("加载 Redis Lua 脚本失败: " + path, e);
        }
    }
}
