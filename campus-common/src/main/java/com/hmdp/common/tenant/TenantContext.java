package com.hmdp.common.tenant;

import java.util.function.Supplier;

/**
 * 租户上下文（fail-closed）：每个请求线程显式声明“当前以什么身份访问数据”。
 * <p>
 * 为什么需要它：MyBatis-Plus 的租户插件会问“要不要给 SQL 追加 shop_id 条件”，
 * 不能靠“shopId 为空就放行”（旧代码的漏洞），而要靠明确的模式：
 * <ul>
 *   <li>MERCHANT：商家视角，只允许读写自己档口（插件追加 shop_id = shopId）；</li>
 *   <li>PLATFORM：管理员视角，可看全平台；</li>
 *   <li>PUBLIC_READONLY：学生/匿名只读视角，跨档口读菜品；</li>
 *   <li>NONE：未声明（默认），任何对租户表的访问都直接抛异常拒绝，而不是放行。</li>
 * </ul>
 * 唯一注入点是 RoleAuthInterceptor（按路径决定），内部任务用 runAsPlatform 显式进入。
 */
public final class TenantContext {

    private static final ThreadLocal<State> HOLDER = new ThreadLocal<>();

    private TenantContext() {
    }

    /** 商家模式：必须带 shopId，否则后续 SQL 会抛异常。 */
    public static void enterMerchant(long shopId) {
        HOLDER.set(new State(TenantMode.MERCHANT, shopId));
    }

    /** 平台/管理员模式：跳过租户过滤。 */
    public static void enterPlatform() {
        HOLDER.set(new State(TenantMode.PLATFORM, null));
    }

    /** 公共只读模式：跳过租户过滤（学生浏览菜品/跨档口搜索）。 */
    public static void enterPublicReadonly() {
        HOLDER.set(new State(TenantMode.PUBLIC_READONLY, null));
    }

    /**
     * 内部任务（MQ 消费者/定时任务）显式以平台模式执行，结束后恢复原上下文（包括异常场景）。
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

    /** 当前模式；未设置时返回 NONE。 */
    public static TenantMode mode() {
        State state = HOLDER.get();
        return state == null ? TenantMode.NONE : state.mode;
    }

    /** 只有商家模式才返回 shopId，其他模式返回 null。 */
    public static Long getShopId() {
        State state = HOLDER.get();
        return state != null && state.mode == TenantMode.MERCHANT ? state.shopId : null;
    }

    /** 请求结束必须清理，防止线程复用导致租户上下文串号。 */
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
