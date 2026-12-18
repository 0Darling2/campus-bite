package com.hmdp.catalog.service;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.catalog.dto.StockReserveItemSnapshot;
import com.hmdp.catalog.dto.StockReserveRequest;
import com.hmdp.catalog.dto.StockReserveResponse;
import com.hmdp.catalog.entity.Dish;
import com.hmdp.catalog.entity.StockReservation;
import com.hmdp.catalog.mapper.DishMapper;
import com.hmdp.catalog.mapper.StockReservationMapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.tenant.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 普通订单库存预占/释放（分布式 Saga 的 catalog 一侧，§3.6.2）。
 * <p>
 * 为什么放在 catalog-service：tb_dish 的唯一属主是 catalog，只有它能改库存；
 * order-service 通过内部接口 + MQ 事件驱动，不在本地直接碰 catalog 的表。
 * <p>
 * 一致性设计：
 * <ul>
 *   <li><b>预占</b>：本地事务内“条件扣库存 + 写预占记录”，任一菜品扣减失败整个事务回滚；
 *       order_id 主键保证同一订单重复调用只生效一次（幂等返回原快照）；</li>
 *   <li><b>释放</b>：用条件 UPDATE 把预占记录从 RESERVED 改成 RELEASED，影响行数=1 才回补库存，
 *       因此用户取消、超时消息、重复 MQ 消息并发时也只回补一次；</li>
 *   <li><b>租户上下文</b>：内部接口和 MQ 消费者不经过 RoleAuthInterceptor，
 *       这里显式用 TenantContext.runAsPlatform 包起来，既满足租户插件 fail-closed，
 *       又明确表达“这是系统内部任务，不是某个商家的请求”。</li>
 * </ul>
 * 注意：这里用 TransactionTemplate 而不是 @Transactional，是为了让“业务拒绝”
 * 抛出的自定义异常先触发事务回滚，再由外层 catch 转成 Result.fail 返回，避免 rollback-only 问题。
 */
@Slf4j
@Service
public class StockReservationService {

    private final DishMapper dishMapper;
    private final StockReservationMapper reservationMapper;
    private final DishCacheService dishCacheService;
    private final TransactionTemplate transactionTemplate;

    public StockReservationService(DishMapper dishMapper, StockReservationMapper reservationMapper,
                                   DishCacheService dishCacheService, PlatformTransactionManager transactionManager) {
        this.dishMapper = dishMapper;
        this.reservationMapper = reservationMapper;
        this.dishCacheService = dishCacheService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * 库存预占。
     * 返回 Result.fail 表示确定性业务拒绝（菜品不可售/库存不足/预占已释放），订单方应作废本次下单；
     * 抛出运行时异常（非业务拒绝）表示系统错误/超时，订单方应保留 status=0 交给对账任务处理。
     */
    public Result<StockReserveResponse> reserve(StockReserveRequest request) {
        try {
            return TenantContext.runAsPlatform(() -> transactionTemplate.execute(status -> doReserve(request)));
        } catch (ReserveRejectedException e) {
            // 业务拒绝：事务已回滚，不留下任何预占记录，返回明确原因给 order-service
            log.info("库存预占被拒绝 orderId={}: {}", request == null ? null : request.getOrderId(), e.getMessage());
            return Result.fail(e.getMessage());
        } catch (DuplicateKeyException e) {
            // 极小概率：同一 orderId 并发预占，另一个事务先插入成功；回查返回幂等结果
            if (request != null && request.getOrderId() != null) {
                StockReservation existing = TenantContext.runAsPlatform(
                        () -> reservationMapper.selectById(request.getOrderId()));
                if (existing != null && existing.getStatus() != null
                        && existing.getStatus() == StockReservation.STATUS_RESERVED) {
                    return Result.ok(toResponse(existing));
                }
                if (existing != null) {
                    return Result.fail("预占已释放，不能重复使用该订单号");
                }
            }
            throw e;
        }
    }

    /** 预占事务体：所有校验都在这里，抛出 ReserveRejectedException 让事务回滚。 */
    private Result<StockReserveResponse> doReserve(StockReserveRequest request) {
        if (request == null || request.getOrderId() == null || request.getStallId() == null
                || request.getItems() == null || request.getItems().isEmpty()) {
            throw new ReserveRejectedException("预占参数不完整");
        }
        Long orderId = request.getOrderId();
        Long stallId = request.getStallId();

        // 1) 幂等：同一 orderId 已存在预占记录 → RESERVED 直接返回原快照（重复调用安全），RELEASED 拒绝
        StockReservation existing = reservationMapper.selectById(orderId);
        if (existing != null) {
            if (existing.getStatus() != null && existing.getStatus() == StockReservation.STATUS_RESERVED) {
                log.info("库存预占幂等命中 orderId={}", orderId);
                return Result.ok(toResponse(existing));
            }
            throw new ReserveRejectedException("预占已释放，不能重复使用该订单号");
        }

        // 2) 校验明细：数量 1..99、dishId 不重复
        List<StockReserveRequest.Item> items = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (StockReserveRequest.Item item : request.getItems()) {
            if (item == null || item.getDishId() == null || item.getQuantity() == null) {
                throw new ReserveRejectedException("购买项参数不完整");
            }
            int qty = item.getQuantity();
            if (qty < 1 || qty > 99) {
                throw new ReserveRejectedException("购买数量必须在 1~99 之间");
            }
            if (!seen.add(item.getDishId())) {
                throw new ReserveRejectedException("同一菜品不能重复提交");
            }
            items.add(item);
        }
        // 按 dishId 升序处理：多个订单并发购买多道菜时，加行锁顺序一致，避免死锁
        items.sort(Comparator.comparing(StockReserveRequest.Item::getDishId));

        // 3) 校验菜品：存在、在售、归属当前档口
        List<Long> dishIds = new ArrayList<>(seen);
        List<Dish> dishes = dishMapper.selectBatchIds(dishIds);
        Map<Long, Dish> dishMap = new HashMap<>();
        if (dishes != null) {
            for (Dish d : dishes) {
                dishMap.put(d.getId(), d);
            }
        }
        for (StockReserveRequest.Item item : items) {
            Dish dish = dishMap.get(item.getDishId());
            if (dish == null || dish.getStatus() == null || dish.getStatus() != 1) {
                throw new ReserveRejectedException("菜品不存在或已下架");
            }
            if (!stallId.equals(dish.getShopId())) {
                throw new ReserveRejectedException("菜品不属于当前档口");
            }
        }

        // 4) 条件扣减库存（防超卖核心）：任一菜品扣减失败直接抛异常回滚整个事务
        List<StockReserveItemSnapshot> snapshots = new ArrayList<>();
        long amount = 0L;
        for (StockReserveRequest.Item item : items) {
            Dish dish = dishMap.get(item.getDishId());
            int rows = dishMapper.deductStock(dish.getId(), stallId, item.getQuantity());
            if (rows != 1) {
                // 影响行数不为 1：可能是库存不足，也可能刚好被下架/改档口；统一提示库存不足
                throw new ReserveRejectedException("菜品「" + dish.getName() + "」库存不足或已下架");
            }
            StockReserveItemSnapshot snap = new StockReserveItemSnapshot();
            snap.setDishId(dish.getId());
            snap.setDishName(dish.getName());
            snap.setPrice(dish.getPrice());
            snap.setQuantity(item.getQuantity());
            long subtotal = dish.getPrice() * item.getQuantity();
            snap.setSubtotal(subtotal);
            snapshots.add(snap);
            amount += subtotal;
        }

        // 5) 写预占记录（order_id 主键，跨服务幂等键）
        StockReservation reservation = new StockReservation();
        reservation.setOrderId(orderId);
        reservation.setShopId(stallId);
        reservation.setUserId(request.getUserId());
        reservation.setStatus(StockReservation.STATUS_RESERVED);
        reservation.setAmount(amount);
        reservation.setItemsJson(JSONUtil.toJsonStr(snapshots));
        reservationMapper.insert(reservation);

        // 6) 库存变了，事务提交后删除菜品详情缓存（详情里有 stock 字段）
        for (Long dishId : dishIds) {
            dishCacheService.evictAfterCommit(dishId);
        }

        StockReserveResponse response = new StockReserveResponse();
        response.setOrderId(orderId);
        response.setStallId(stallId);
        response.setAmount(amount);
        response.setStatus(StockReservation.STATUS_RESERVED);
        response.setItems(snapshots);
        return Result.ok(response);
    }

    /**
     * 释放预占（订单取消/拒单/超时后调用；内部 HTTP 与 MQ order.cancelled 共用同一入口）。
     * 幂等：预占不存在或已释放都直接返回成功，不重复回补库存。
     */
    public Result<Void> release(Long orderId) {
        if (orderId == null) {
            return Result.fail("缺少 orderId");
        }
        try {
            return TenantContext.runAsPlatform(() -> transactionTemplate.execute(status -> {
                StockReservation reservation = reservationMapper.selectById(orderId);
                if (reservation == null) {
                    // 预占从未成功（如校验失败直接拒绝的单），没有库存需要回补
                    log.info("释放预占：记录不存在，忽略 orderId={}", orderId);
                    return Result.ok();
                }
                if (reservation.getStatus() != null && reservation.getStatus() == StockReservation.STATUS_RELEASED) {
                    log.info("释放预占：已释放，幂等跳过 orderId={}", orderId);
                    return Result.ok();
                }
                // 条件更新：只有从 RESERVED 改成 RELEASED 成功的那一次才回补库存（并发只会有一个赢家）
                int rows = reservationMapper.markReleased(orderId);
                if (rows != 1) {
                    log.info("释放预占：状态已被并发修改，跳过回补 orderId={}", orderId);
                    return Result.ok();
                }
                List<StockReserveItemSnapshot> items = parseItems(reservation.getItemsJson());
                for (StockReserveItemSnapshot item : items) {
                    if (item.getDishId() == null || item.getQuantity() == null) {
                        continue;
                    }
                    dishMapper.restoreStock(item.getDishId(), reservation.getShopId(), item.getQuantity());
                    // 库存回补后同样失效菜品详情缓存
                    dishCacheService.evictAfterCommit(item.getDishId());
                }
                log.info("释放预占成功 orderId={} 回补菜品数={}", orderId, items.size());
                return Result.ok();
            }));
        } catch (Exception e) {
            log.error("释放预占失败 orderId={}", orderId, e);
            return Result.fail("释放预占失败，请稍后重试");
        }
    }

    /** 查询预占记录（给 order-service 对账任务用：判断 status=0 订单是否已经预占成功）。 */
    public Result<StockReservation> getReservation(Long orderId) {
        if (orderId == null) {
            return Result.fail("缺少 orderId");
        }
        StockReservation reservation = TenantContext.runAsPlatform(() -> reservationMapper.selectById(orderId));
        if (reservation != null) {
            // 把持久化的 itemsJson 解析成结构化明细，随查询结果一起返回；
            // order-service 对账任务据此补全 status=0 临时订单的金额/明细（否则补全时 items 会是空的）。
            reservation.setItems(parseItems(reservation.getItemsJson()));
        }
        return Result.ok(reservation);
    }

    private StockReserveResponse toResponse(StockReservation reservation) {
        StockReserveResponse response = new StockReserveResponse();
        response.setOrderId(reservation.getOrderId());
        response.setStallId(reservation.getShopId());
        response.setAmount(reservation.getAmount());
        response.setStatus(reservation.getStatus());
        response.setItems(parseItems(reservation.getItemsJson()));
        return response;
    }

    private List<StockReserveItemSnapshot> parseItems(String itemsJson) {
        if (StrUtil.isBlank(itemsJson)) {
            return Collections.emptyList();
        }
        try {
            List<StockReserveItemSnapshot> list = JSONUtil.toList(itemsJson, StockReserveItemSnapshot.class);
            return list == null ? Collections.emptyList() : list;
        } catch (Exception e) {
            log.error("解析预占快照失败 itemsJson={}", itemsJson, e);
            return Collections.emptyList();
        }
    }

    /** 内部异常：表示“确定性业务拒绝”，由外层 catch 后转成 Result.fail，并让事务回滚。 */
    private static final class ReserveRejectedException extends RuntimeException {
        private ReserveRejectedException(String message) {
            super(message);
        }
    }
}
