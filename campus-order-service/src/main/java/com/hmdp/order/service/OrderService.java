package com.hmdp.order.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.common.api.Result;
import com.hmdp.common.tenant.TenantContext;
import com.hmdp.order.client.CatalogClient;
import com.hmdp.order.dto.CreateOrderRequest;
import com.hmdp.order.dto.OrderItemVO;
import com.hmdp.order.dto.OrderVO;
import com.hmdp.order.dto.StockItemSnapshot;
import com.hmdp.order.entity.Order;
import com.hmdp.order.entity.OrderItem;
import com.hmdp.order.mapper.OrderItemMapper;
import com.hmdp.order.mapper.OrderMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 订单核心业务（D3）：普通下单 Saga、状态机流转、查询与对账。
 * <p>
 * 普通下单（§3.6.2）四步：
 * <ol>
 *   <li>校验参数 + 幂等预检（同一 user_id + idempotencyKey 直接返回原订单）；</li>
 *   <li>生成 orderId，先落一条 status=0(CREATING) 的临时订单（唯一索引 uk_user_idem 兜底并发）；</li>
 *   <li>调用 catalog-service 内部接口预占库存（orderId 幂等键，条件 UPDATE 防超卖）；</li>
 *   <li>预占成功 → 本地事务条件更新 0→10 + 写明细快照（金额/菜名来自 catalog 快照）；
 *       预占被业务拒绝 → 删除临时订单（不落库）并返回原因；
 *       catalog 超时/不可达（结果未知）→ 保留 status=0，返回“处理中”，由对账任务补全或取消。</li>
 * </ol>
 * 取消/拒单/超时：本地事务条件 UPDATE 10→40 成功后才在 afterCommit 发布 order.cancelled，
 * 由 catalog-service 幂等释放库存（MQ 开启走 MQ，关闭时直连内部 HTTP）。
 * <p>
 * 关于事务：这里统一用 TransactionTemplate 而不是 @Transactional 注解，
 * 因为下单流程中间夹着跨服务 HTTP 调用，必须把“写临时单”“预占”“回填订单”分成独立短事务，
 * 不能用一个长事务包住远程调用（会长时间占着数据库连接和行锁）。
 */
@Slf4j
@Service
public class OrderService {

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final CatalogClient catalogClient;
    private final OrderEventPublisher eventPublisher;
    private final RedisIdWorker idWorker;
    private final TransactionTemplate transactionTemplate;

    /** 普通订单超时自动取消秒数（默认 15 分钟；验收脚本会设成几秒方便测 D1–D4） */
    @Value("${campus.order.timeout-seconds:900}")
    private long timeoutSeconds;

    /** status=0 临时订单超过多少秒由对账任务处理（默认 60 秒） */
    @Value("${campus.order.reconcile-seconds:60}")
    private long reconcileSeconds;

    public OrderService(OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                        CatalogClient catalogClient, OrderEventPublisher eventPublisher,
                        RedisIdWorker idWorker, PlatformTransactionManager transactionManager) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.catalogClient = catalogClient;
        this.eventPublisher = eventPublisher;
        this.idWorker = idWorker;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ========================================================================
    // 一、学生侧：下单 / 我的订单 / 详情 / 取消
    // ========================================================================

    /**
     * 普通下单（POST /campus/orders）。
     * userId 由控制器从 UserHolder 取出，绝不从请求体读取。
     */
    public Result<OrderVO> create(Long userId, CreateOrderRequest request) {
        String validateError = validateCreateRequest(request);
        if (validateError != null) {
            return Result.fail(validateError);
        }
        if (userId == null) {
            return Result.fail("未登录");
        }
        final String idemKey = request.getIdempotencyKey().trim();
        // 学生请求上下文是 PUBLIC_READONLY（跳过租户过滤），这里显式带 user_id 条件保证只看自己的数据；
        // 包一层 runAsPlatform 是为了不依赖调用线程的上下文（命令行/测试调用也安全）
        return TenantContext.runAsPlatform(() -> doCreate(userId, request, idemKey));
    }

    private Result<OrderVO> doCreate(Long userId, CreateOrderRequest request, String idemKey) {
        // 1) 幂等预检：已有同 (user_id, idempotency_key) 订单
        Order existing = findByIdempotencyKey(userId, idemKey);
        if (existing != null) {
            return handleExisting(existing);
        }

        // 2) 生成订单号，先插入 status=0 的临时订单（金额先写 0，预占成功后回填）
        long orderId = idWorker.nextId("order");
        Order order = new Order();
        order.setId(orderId);
        order.setUserId(userId);
        order.setShopId(request.getStallId());
        order.setChannel(Order.CHANNEL_NORMAL);
        order.setStatus(Order.STATUS_CREATING);
        order.setAmount(0L);
        order.setIdempotencyKey(idemKey);
        order.setRemark(StrUtil.trimToNull(request.getRemark()));
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            // 并发重放同一幂等键：唯一索引 uk_user_idem 只放行一个事务，其余在这里回查原订单
            log.info("并发同幂等键冲突，回查原订单 userId={} key={}", userId, idemKey);
            Order dup = waitForOrderReady(userId, idemKey);
            if (dup != null && dup.getStatus() != null && dup.getStatus() >= Order.STATUS_WAITING_ACCEPT) {
                return Result.ok(toVO(dup, loadItemsForOrder(dup.getId())));
            }
            if (dup == null) {
                return Result.fail("下单失败，请重试");
            }
            return Result.fail("订单处理中，请稍后查询");
        }

        // 3) 调用 catalog 预占库存（orderId 为幂等键；连接 500ms / 读取 1500ms 超时）
        CatalogClient.ReserveResult reserve;
        try {
            reserve = catalogClient.reserve(orderId, userId, request.getStallId(), request.getItems());
        } catch (CatalogClient.CatalogUnavailableException e) {
            // 结果未知（超时/宕机）：不能贸然删单（可能 catalog 已扣库存）；保留 status=0 交给对账任务
            log.warn("库存预占结果未知，订单保留 status=0 等待对账 orderId={}: {}", orderId, e.getMessage());
            return Result.fail("下单处理中，请稍后在我的订单中查看");
        }

        if (reserve == null || !reserve.isSuccess()) {
            // 4a) 确定性业务拒绝（菜品不存在/已下架/跨档口/库存不足）：catalog 事务已回滚，没有预占记录
            //     删除临时 status=0 订单，满足 O5/O6 “拒绝下单，订单不落库”
            String errorMsg = reserve == null ? "下单失败" : StrUtil.blankToDefault(reserve.getErrorMsg(), "下单失败");
            int deleted = orderMapper.delete(new QueryWrapper<Order>()
                    .eq("id", orderId)
                    .eq("status", Order.STATUS_CREATING));
            log.info("库存预占被拒绝，清理临时订单 orderId={} deleted={} reason={}", orderId, deleted, errorMsg);
            return Result.fail(errorMsg);
        }

        // 4b) 预占成功：本地事务回填 status=10 + amount，并写入菜品快照明细
        boolean completed = completeOrderFromReserve(orderId, reserve);
        if (!completed) {
            // 极端情况：回填条件更新影响 0 行（对账任务已处理或订单被清理），回查当前结果
            Order current = orderMapper.selectById(orderId);
            if (current != null && current.getStatus() != null
                    && current.getStatus() >= Order.STATUS_WAITING_ACCEPT && current.getStatus() != Order.STATUS_CANCELLED) {
                return Result.ok(toVO(current, loadItemsForOrder(orderId)));
            }
            return Result.fail("订单状态异常，请稍后查询");
        }
        Order saved = orderMapper.selectById(orderId);
        return Result.ok(toVO(saved, loadItemsForOrder(orderId)));
    }

    /** 已有幂等键订单的处理：已创建直接返回原订单；仍在 CREATING 则短暂轮询等待回填结果。 */
    private Result<OrderVO> handleExisting(Order existing) {
        if (existing.getStatus() != null && existing.getStatus() >= Order.STATUS_WAITING_ACCEPT) {
            return Result.ok(toVO(existing, loadItemsForOrder(existing.getId())));
        }
        // status=0：可能另一个并发请求刚插入、正在等 catalog 预占返回；短轮询最多约 1.8 秒
        Order ready = waitForOrderReady(existing.getUserId(), existing.getIdempotencyKey());
        if (ready != null && ready.getStatus() != null && ready.getStatus() >= Order.STATUS_WAITING_ACCEPT) {
            return Result.ok(toVO(ready, loadItemsForOrder(ready.getId())));
        }
        return Result.fail("订单处理中，请稍后查询");
    }

    /**
     * 并发同幂等键失败后，短暂等待赢家订单从 status=0 回填为 10。
     * 这样 O3“同 key 并发 10 次，其余返回原单”才不会因为赢家还在调 catalog 而拿到“处理中”。
     */
    private Order waitForOrderReady(Long userId, String idemKey) {
        Order current = null;
        for (int i = 0; i < 15; i++) {
            current = findByIdempotencyKey(userId, idemKey);
            if (current == null) {
                return null;
            }
            if (current.getStatus() != null && current.getStatus() >= Order.STATUS_WAITING_ACCEPT) {
                return current;
            }
            try {
                Thread.sleep(120);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return current;
    }

    /** 按 (user_id, idempotency_key) 查订单。 */
    private Order findByIdempotencyKey(Long userId, String idemKey) {
        return orderMapper.selectOne(new QueryWrapper<Order>()
                .eq("user_id", userId)
                .eq("idempotency_key", idemKey));
    }

    /**
     * 预占成功后的回填事务：条件 UPDATE status 0→10 + 写明细快照 + afterCommit 发超时延迟消息。
     * 条件更新影响 0 行说明订单状态已不是 CREATING（被并发处理），直接返回 false 不再插明细。
     */
    private boolean completeOrderFromReserve(Long orderId, CatalogClient.ReserveResult reserve) {
        Boolean done = transactionTemplate.execute(status -> {
            int rows = orderMapper.completeCreating(orderId, reserve.getAmount());
            if (rows != 1) {
                return false;
            }
            insertItems(orderId, reserve.getStallId(), reserve.getItems());
            // 只有订单真正进入待接单(10)才发超时延迟消息；事务提交后才发，避免回滚了还发消息
            registerAfterCommit(() -> eventPublisher.sendTimeoutDelay(orderId));
            return true;
        });
        return Boolean.TRUE.equals(done);
    }

    /** 把 catalog 返回的菜品快照逐条写入 tb_order_item（快照不可变，后续改价不影响历史订单）。 */
    private void insertItems(Long orderId, Long shopId, List<StockItemSnapshot> snapshots) {
        if (snapshots == null) {
            return;
        }
        for (StockItemSnapshot s : snapshots) {
            OrderItem item = new OrderItem();
            item.setOrderId(orderId);
            item.setShopId(shopId);
            item.setDishId(s.getDishId());
            item.setVoucherId(null);
            item.setDishName(s.getDishName());
            item.setPrice(s.getPrice());
            item.setQuantity(s.getQuantity());
            item.setSubtotal(s.getSubtotal());
            orderItemMapper.insert(item);
        }
    }

    /** 我的订单分页（仅本人，过滤内部态 status=0，普通+秒杀统一）。 */
    public Result<Page<OrderVO>> myOrders(Long userId, Integer status, Integer current, Integer size) {
        if (userId == null) {
            return Result.fail("未登录");
        }
        QueryWrapper<Order> wrapper = new QueryWrapper<Order>()
                .eq("user_id", userId)
                .ge("status", Order.STATUS_WAITING_ACCEPT);
        if (status != null) {
            wrapper.eq("status", status);
        }
        wrapper.orderByDesc("create_time", "id");
        Page<Order> page = orderMapper.selectPage(new Page<>(pageNo(current), pageSize(size)), wrapper);
        List<OrderVO> vos = toVOList(page.getRecords());
        Page<OrderVO> voPage = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        voPage.setRecords(vos);
        return Result.ok(voPage);
    }

    /** 学生查看自己的订单详情；非本人或不存在统一返回“订单不存在”（不泄露存在性）。 */
    public Result<OrderVO> myOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectOne(new QueryWrapper<Order>()
                .eq("id", orderId)
                .eq("user_id", userId)
                .ge("status", Order.STATUS_WAITING_ACCEPT));
        if (order == null) {
            return Result.fail("订单不存在");
        }
        return Result.ok(toVO(order, loadItemsForOrder(orderId)));
    }

    /**
     * 学生取消自己的待接单订单（仅 channel=1 普通单且 status=10）。
     * 本地事务条件 UPDATE 成功后才在 afterCommit 通知 catalog 释放库存；
     * 条件更新保证：取消与超时/商家拒单并发时只有一方成功，不会重复释放。
     */
    public Result<OrderVO> cancelByStudent(Long userId, Long orderId) {
        if (userId == null || orderId == null) {
            return Result.fail("订单不存在或当前状态不可取消");
        }
        return TenantContext.runAsPlatform(() -> {
            Boolean updated = transactionTemplate.execute(status -> {
                int rows = orderMapper.update(null, new UpdateWrapper<Order>()
                        .set("status", Order.STATUS_CANCELLED)
                        .set("cancel_reason", "用户取消")
                        .eq("id", orderId)
                        .eq("user_id", userId)
                        .eq("channel", Order.CHANNEL_NORMAL)
                        .eq("status", Order.STATUS_WAITING_ACCEPT));
                if (rows != 1) {
                    return false;
                }
                registerAfterCommit(() -> eventPublisher.publishOrderCancelled(orderId));
                return true;
            });
            if (!Boolean.TRUE.equals(updated)) {
                return Result.fail("订单不存在或当前状态不可取消");
            }
            Order order = orderMapper.selectOne(new QueryWrapper<Order>()
                    .eq("id", orderId)
                    .eq("user_id", userId));
            return Result.ok(toVO(order, loadItemsForOrder(orderId)));
        });
    }

    // ========================================================================
    // 二、商家侧：本档口订单列表/详情/接单/完成/拒单（租户插件自动按 shop_id 隔离）
    // ========================================================================

    /** 本档口订单分页（租户插件自动追加 shop_id = 当前商家；过滤内部态 status=0）。 */
    public Result<Page<OrderVO>> merchantOrders(Integer status, Integer current, Integer size) {
        QueryWrapper<Order> wrapper = new QueryWrapper<Order>().ge("status", Order.STATUS_WAITING_ACCEPT);
        if (status != null) {
            wrapper.eq("status", status);
        }
        wrapper.orderByDesc("create_time", "id");
        Page<Order> page = orderMapper.selectPage(new Page<>(pageNo(current), pageSize(size)), wrapper);
        Page<OrderVO> voPage = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        voPage.setRecords(toVOList(page.getRecords()));
        return Result.ok(voPage);
    }

    /** 本档口订单详情：别家档口订单被租户插件过滤后查不到 → 统一提示不属于当前档口。 */
    public Result<OrderVO> merchantOrder(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || order.getStatus() == null || order.getStatus() < Order.STATUS_WAITING_ACCEPT) {
            return Result.fail("订单不存在或不属于当前档口");
        }
        return Result.ok(toVO(order, loadItemsForOrder(orderId)));
    }

    /** 商家接单：条件更新 10→20（WHERE shop_id 由租户插件自动追加）。 */
    public Result<OrderVO> accept(Long orderId) {
        int rows = orderMapper.update(null, new UpdateWrapper<Order>()
                .set("status", Order.STATUS_PREPARING)
                .eq("id", orderId)
                .eq("status", Order.STATUS_WAITING_ACCEPT));
        if (rows != 1) {
            return Result.fail("订单不存在或当前状态不允许接单");
        }
        Order order = orderMapper.selectById(orderId);
        return Result.ok(toVO(order, loadItemsForOrder(orderId)));
    }

    /** 商家完成订单：条件更新 20→30。 */
    public Result<OrderVO> complete(Long orderId) {
        int rows = orderMapper.update(null, new UpdateWrapper<Order>()
                .set("status", Order.STATUS_COMPLETED)
                .eq("id", orderId)
                .eq("status", Order.STATUS_PREPARING));
        if (rows != 1) {
            return Result.fail("订单不存在或当前状态不允许完成");
        }
        Order order = orderMapper.selectById(orderId);
        return Result.ok(toVO(order, loadItemsForOrder(orderId)));
    }

    /** 商家拒单：条件更新 10→40，afterCommit 通知 catalog 释放库存。 */
    public Result<OrderVO> reject(Long orderId, String reason) {
        String cancelReason = StrUtil.isBlank(reason) ? "商家拒单" : "商家拒单：" + StrUtil.maxLength(reason.trim(), 200);
        Boolean updated = transactionTemplate.execute(status -> {
            int rows = orderMapper.update(null, new UpdateWrapper<Order>()
                    .set("status", Order.STATUS_CANCELLED)
                    .set("cancel_reason", cancelReason)
                    .eq("id", orderId)
                    .eq("channel", Order.CHANNEL_NORMAL)
                    .eq("status", Order.STATUS_WAITING_ACCEPT));
            if (rows != 1) {
                return false;
            }
            registerAfterCommit(() -> eventPublisher.publishOrderCancelled(orderId));
            return true;
        });
        if (!Boolean.TRUE.equals(updated)) {
            return Result.fail("订单不存在或当前状态不允许拒单");
        }
        Order order = orderMapper.selectById(orderId);
        return Result.ok(toVO(order, loadItemsForOrder(orderId)));
    }

    // ========================================================================
    // 三、管理员侧：全平台订单审计（PLATFORM 模式跳过租户过滤）
    // ========================================================================

    public Result<Page<OrderVO>> adminOrders(Integer status, Integer current, Integer size) {
        return TenantContext.runAsPlatform(() -> {
            QueryWrapper<Order> wrapper = new QueryWrapper<Order>().ge("status", Order.STATUS_WAITING_ACCEPT);
            if (status != null) {
                wrapper.eq("status", status);
            }
            wrapper.orderByDesc("create_time", "id");
            Page<Order> page = orderMapper.selectPage(new Page<>(pageNo(current), pageSize(size)), wrapper);
            Page<OrderVO> voPage = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
            voPage.setRecords(toVOList(page.getRecords()));
            return Result.ok(voPage);
        });
    }

    // ========================================================================
    // 四、超时自动取消 & status=0 对账（定时任务兜底 / MQ 监听器 / 对账调用）
    // ========================================================================

    /** 供 MQ 超时监听器调用的超时取消入口（内部包 platform 上下文）。 */
    public boolean cancelTimeout(Long orderId) {
        if (orderId == null) {
            return false;
        }
        return TenantContext.runAsPlatform(() -> cancelTimeoutInternal(orderId));
    }

    /**
     * 超时取消的核心：条件 UPDATE status 10→40 AND channel=1。
     * 只有影响行数=1 时才在 afterCommit 通知 catalog 释放库存：
     * - 已接单(20)/已完成(30)/已取消(40) 的订单影响 0 行，直接跳过（幂等，重复消息安全）；
     * - 用户取消与超时取消并发时只有一个影响 1 行，库存只回补一次。
     */
    private boolean cancelTimeoutInternal(Long orderId) {
        Boolean updated = transactionTemplate.execute(status -> {
            int rows = orderMapper.update(null, new UpdateWrapper<Order>()
                    .set("status", Order.STATUS_CANCELLED)
                    .set("cancel_reason", "超时未接单自动取消")
                    .eq("id", orderId)
                    .eq("channel", Order.CHANNEL_NORMAL)
                    .eq("status", Order.STATUS_WAITING_ACCEPT));
            if (rows != 1) {
                return false;
            }
            registerAfterCommit(() -> eventPublisher.publishOrderCancelled(orderId));
            return true;
        });
        return Boolean.TRUE.equals(updated);
    }

    /**
     * 定时扫描超时未接单订单（兜底 MQ 延迟消息丢失/本地未启用 MQ 的情况）。
     *
     * @return 本次实际取消的订单数
     */
    public int timeoutScan() {
        return TenantContext.runAsPlatform(() -> {
            LocalDateTime deadline = LocalDateTime.now().minusSeconds(timeoutSeconds);
            List<Order> stale = orderMapper.selectList(new QueryWrapper<Order>()
                    .eq("channel", Order.CHANNEL_NORMAL)
                    .eq("status", Order.STATUS_WAITING_ACCEPT)
                    .lt("create_time", deadline)
                    .last("LIMIT 100"));
            int cancelled = 0;
            for (Order o : stale) {
                if (cancelTimeoutInternal(o.getId())) {
                    cancelled++;
                    log.info("超时自动取消订单 orderId={}", o.getId());
                }
            }
            return cancelled;
        });
    }

    /**
     * 对账任务的最小实现（§3.6.2）：扫描超过 reconcileSeconds 仍停留在 status=0 的订单。
     * - 查 catalog 预占记录：RESERVED → 说明库存已扣但回填失败，按快照补全订单（0→10）；
     * - 无预占记录或已 RELEASED → 说明预占未成功，条件更新 0→40 并告警。
     * 注：catalog 侧“有预占记录但 order-service 无订单”的孤儿预占扫描未实现（跨服务需额外接口），
     * 作为已知边界在 README 说明。
     */
    public int reconcileScan() {
        return TenantContext.runAsPlatform(() -> {
            LocalDateTime deadline = LocalDateTime.now().minusSeconds(reconcileSeconds);
            List<Order> stale = orderMapper.selectList(new QueryWrapper<Order>()
                    .eq("status", Order.STATUS_CREATING)
                    .lt("create_time", deadline)
                    .last("LIMIT 100"));
            int handled = 0;
            for (Order o : stale) {
                CatalogClient.ReservationInfo info;
                try {
                    info = catalogClient.getReservation(o.getId());
                } catch (CatalogClient.CatalogUnavailableException e) {
                    // catalog 不可用：本轮跳过，下一轮对账再试
                    log.warn("对账查询 catalog 失败，跳过本轮 orderId={}", o.getId());
                    continue;
                }
                if (info != null && info.getStatus() != null && info.getStatus() == 1) {
                    // 已预占但订单没回填：按 catalog 快照补全订单
                    CatalogClient.ReserveResult rr = new CatalogClient.ReserveResult();
                    rr.setSuccess(true);
                    rr.setOrderId(o.getId());
                    rr.setStallId(o.getShopId());
                    rr.setAmount(info.getAmount());
                    rr.setItems(info.getItems());
                    boolean completed = completeOrderFromReserve(o.getId(), rr);
                    if (completed) {
                        handled++;
                        log.warn("对账补全 status=0 订单 orderId={} amount={}", o.getId(), info.getAmount());
                    }
                } else {
                    // 从未预占成功或预占已释放：取消临时订单
                    int rows = orderMapper.update(null, new UpdateWrapper<Order>()
                            .set("status", Order.STATUS_CANCELLED)
                            .set("cancel_reason", "对账：库存预占未完成")
                            .eq("id", o.getId())
                            .eq("status", Order.STATUS_CREATING));
                    if (rows == 1) {
                        handled++;
                        log.warn("对账取消未完成预占的临时订单 orderId={}", o.getId());
                    }
                }
            }
            return handled;
        });
    }

    // ========================================================================
    // 四.5、D4：秒杀落单（MQ 消费者调用；order-service 是唯一写 tb_order 的服务）
    // ========================================================================

    /**
     * 秒杀消息落单：在本地事务内插入 tb_order(channel=2,status=10) + tb_order_item(voucher_id,...)，
     * 提交后发布 catalog.seckill.deduct 事件通知 catalog-service 扣减 DB 库存。
     * <p>
     * 幂等：orderId 是 tb_order 主键，重复消息先 selectById 命中直接跳过落库，并幂等重发一次扣减事件
     * （catalog 侧有 tb_seckill_deduction 主键去重，重发不会重复扣库存，还能自愈“落库后扣减事件丢失”）。
     *
     * @return true 表示本次新落单；false 表示重复消息跳过
     */
    public boolean createSeckillOrder(Long orderId, Long userId, Long voucherId, Long shopId,
                                      String title, Long price) {
        if (orderId == null || userId == null || voucherId == null || shopId == null
                || StrUtil.isBlank(title) || price == null || price < 0) {
            throw new IllegalArgumentException("秒杀消息字段不完整");
        }
        Boolean created = TenantContext.runAsPlatform(() -> {
            Order existing = orderMapper.selectById(orderId);
            if (existing != null) {
                log.info("秒杀订单已存在，幂等跳过落库 orderId={} status={}", orderId, existing.getStatus());
                return false;
            }
            try {
                return transactionTemplate.execute(status -> {
                    Order order = new Order();
                    order.setId(orderId);
                    order.setUserId(userId);
                    order.setShopId(shopId);
                    order.setChannel(Order.CHANNEL_SECKILL);
                    order.setStatus(Order.STATUS_WAITING_ACCEPT);
                    order.setAmount(price);
                    // 秒杀单不使用普通单幂等键（NULL 不参与唯一索引冲突）
                    order.setIdempotencyKey(null);
                    order.setRemark(StrUtil.maxLength(title, 200));
                    orderMapper.insert(order);

                    OrderItem item = new OrderItem();
                    item.setOrderId(orderId);
                    item.setShopId(shopId);
                    item.setDishId(null);
                    item.setVoucherId(voucherId);
                    item.setDishName(title);
                    item.setPrice(price);
                    item.setQuantity(1);
                    item.setSubtotal(price);
                    orderItemMapper.insert(item);

                    // 事务提交后再发扣减事件：避免订单回滚了还去扣 catalog DB 库存
                    registerAfterCommit(() -> eventPublisher.publishSeckillDeduct(orderId, voucherId));
                    return true;
                });
            } catch (DuplicateKeyException e) {
                // 并发重复消息：另一个消费者先插入，按幂等跳过
                log.info("秒杀订单并发重复，按幂等跳过 orderId={}", orderId);
                return false;
            }
        });
        if (!Boolean.TRUE.equals(created)) {
            // 重复消息：幂等重发扣减事件，catalog 按 orderId 去重，不重复扣库存
            eventPublisher.publishSeckillDeduct(orderId, voucherId);
            return false;
        }
        return true;
    }

    // ========================================================================
    // 五、参数校验 / 视图转换 / 内部工具
    // ========================================================================

    /** 下单参数校验：全部返回中文原因，校验失败不写库、不调远程。 */
    private String validateCreateRequest(CreateOrderRequest request) {
        if (request == null) {
            return "请求参数不能为空";
        }
        if (request.getStallId() == null) {
            return "缺少档口 ID";
        }
        if (StrUtil.isBlank(request.getIdempotencyKey())) {
            return "缺少幂等键 idempotencyKey";
        }
        if (request.getIdempotencyKey().trim().length() > 64) {
            return "幂等键长度不能超过 64";
        }
        if (request.getRemark() != null && request.getRemark().length() > 255) {
            return "备注长度不能超过 255";
        }
        if (request.getItems() == null || request.getItems().isEmpty()) {
            return "购买清单不能为空";
        }
        if (request.getItems().size() > 50) {
            return "单次下单菜品种类过多";
        }
        Set<Long> dishIds = new HashSet<>();
        for (CreateOrderRequest.Item item : request.getItems()) {
            if (item == null || item.getDishId() == null) {
                return "菜品 ID 不能为空";
            }
            if (item.getQuantity() == null || item.getQuantity() < 1 || item.getQuantity() > 99) {
                return "购买数量必须在 1~99 之间";
            }
            if (!dishIds.add(item.getDishId())) {
                return "同一菜品不能重复提交";
            }
        }
        return null;
    }

    /** 单订单查明细（路径：GET 详情/下单返回/取消返回）。 */
    private List<OrderItem> loadItemsForOrder(Long orderId) {
        if (orderId == null) {
            return Collections.emptyList();
        }
        List<OrderItem> list = orderItemMapper.selectList(new QueryWrapper<OrderItem>().eq("order_id", orderId));
        return list == null ? Collections.emptyList() : list;
    }

    /** 批量查明细并转 VO 列表（列表页避免 N+1 查询）。 */
    private List<OrderVO> toVOList(List<Order> orders) {
        if (orders == null || orders.isEmpty()) {
            return new ArrayList<>();
        }
        List<Long> orderIds = new ArrayList<>();
        for (Order o : orders) {
            orderIds.add(o.getId());
        }
        // 一次 SQL 查回本页所有明细，按 orderId 分组；租户插件在商家模式下会给这里也追加 shop_id
        List<OrderItem> items = orderItemMapper.selectList(
                new QueryWrapper<OrderItem>().in("order_id", orderIds));
        Map<Long, List<OrderItem>> grouped = new HashMap<>();
        if (items != null) {
            for (OrderItem item : items) {
                grouped.computeIfAbsent(item.getOrderId(), k -> new ArrayList<>()).add(item);
            }
        }
        List<OrderVO> vos = new ArrayList<>();
        for (Order o : orders) {
            vos.add(toVO(o, grouped.getOrDefault(o.getId(), Collections.emptyList())));
        }
        return vos;
    }

    private OrderVO toVO(Order order, List<OrderItem> items) {
        if (order == null) {
            return null;
        }
        OrderVO vo = new OrderVO();
        vo.setOrderId(order.getId());
        vo.setShopId(order.getShopId());
        vo.setChannel(order.getChannel());
        vo.setStatus(order.getStatus());
        vo.setAmount(order.getAmount());
        vo.setRemark(order.getRemark());
        vo.setCancelReason(order.getCancelReason());
        vo.setCreateTime(order.getCreateTime());
        List<OrderItemVO> itemVos = new ArrayList<>();
        if (items != null) {
            for (OrderItem item : items) {
                OrderItemVO iv = new OrderItemVO();
                iv.setDishId(item.getDishId());
                iv.setVoucherId(item.getVoucherId());
                iv.setDishName(item.getDishName());
                iv.setPrice(item.getPrice());
                iv.setQuantity(item.getQuantity());
                iv.setSubtotal(item.getSubtotal());
                itemVos.add(iv);
            }
        }
        vo.setItems(itemVos);
        return vo;
    }

    private int pageNo(Integer current) {
        return current == null || current < 1 ? 1 : current;
    }

    private int pageSize(Integer size) {
        if (size == null || size < 1) {
            return 10;
        }
        return Math.min(size, 100);
    }

    /**
     * 把通知动作挂到当前事务的 afterCommit（事务没提交就不通知 catalog，避免回滚后误释放库存）；
     * 若当前没有事务同步（理论上不会发生），则立即执行。
     */
    private void registerAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
