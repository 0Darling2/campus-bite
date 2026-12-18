package com.hmdp.config;

import com.hmdp.common.tenant.TenantMode;

import java.util.function.Supplier;

/**
 * 租户上下文（fail-closed）：仅由 RoleAuthInterceptor / 内部任务显式入口注入，业务代码只读。
 * 未设置时 mode() == NONE，访问租户表会抛 TenantContextMissingException。
 */
public final class TenantContext {

    private static final ThreadLocal<State> HOLDER = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void enterMerchant(long shopId) {
        HOLDER.set(new State(TenantMode.MERCHANT, shopId));
    }

    public static void enterPlatform() {
        HOLDER.set(new State(TenantMode.PLATFORM, null));
    }

    public static void enterPublicReadonly() {
        HOLDER.set(new State(TenantMode.PUBLIC_READONLY, null));
    }

    /**
     * 内部任务（MQ 消费者/定时任务）显式进入平台模式，执行后恢复原上下文。
     */
    public static <T> T runAsPlatform(Supplier<T> job) {
        State previous = HOLDER.get();
        enterPlatform();
        try {
            return job.get();
        } finally {
            if (previous == null) {
                HOLDER.remove();
            } else {
                HOLDER.set(previous);
            }
        }
    }

    public static void runAsPlatform(Runnable job) {
        runAsPlatform(() -> {
            job.run();
            return null;
        });
    }

    public static TenantMode mode() {
        State state = HOLDER.get();
        return state == null ? TenantMode.NONE : state.mode;
    }

    /**
     * 仅 MERCHANT 模式下返回档口 ID；其它模式返回 null。
     */
    public static Long getShopId() {
        State state = HOLDER.get();
        return state != null && state.mode == TenantMode.MERCHANT ? state.shopId : null;
    }

    /**
     * 兼容旧代码的入口；非空时等价于 enterMerchant。
     */
    @Deprecated
    public static void setShopId(Long shopId) {
        if (shopId == null) {
            HOLDER.remove();
        } else {
            enterMerchant(shopId);
        }
    }

    public static void clear() {
        HOLDER.remove();
    }

    private static final class State {
        private final TenantMode mode;
        private final Long shopId;

        private State(TenantMode mode, Long shopId) {
            this.mode = mode;
            this.shopId = shopId;
        }
    }
}
