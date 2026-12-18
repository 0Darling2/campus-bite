package com.hmdp.order.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.hmdp.common.tenant.TenantContext;
import com.hmdp.common.tenant.TenantContextMissingException;
import com.hmdp.common.tenant.TenantMode;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 订单服务的 MyBatis-Plus 配置：分页插件 + 租户插件（fail-closed，与 D2 catalog 同款规则）。
 * <p>
 * 租户表：tb_order、tb_order_item（都带 shop_id）。
 * <ul>
 *   <li>MERCHANT 模式（/merchant/orders/**）：插件自动追加 shop_id = 当前商家，商家只能看/改自己档口的订单；</li>
 *   <li>PLATFORM 模式（/admin/orders/** 与定时任务 runAsPlatform）：跳过过滤，可看全平台订单；</li>
 *   <li>PUBLIC_READONLY 模式（学生 /campus/orders/**）：跳过过滤，但 SQL 必须显式带 user_id 条件
 *       保证学生只看自己的订单（业务代码已显式写 user_id）；</li>
 *   <li>NONE 模式：访问租户表直接抛异常，防止定时任务/消费者忘记声明上下文导致数据泄露。</li>
 * </ul>
 */
@Configuration
public class MybatisConfig {

    /** 租户表清单（带 shop_id 列，新增表必须同步加入） */
    private static final Set<String> TENANT_TABLES = new HashSet<>(Arrays.asList(
            "tb_order",
            "tb_order_item"
    ));

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(tenantLineHandler()));
        // 分页插件必须放在最后
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }

    /** 包级可见，便于 MybatisConfigTest 直接断言四种租户模式。 */
    static TenantLineHandler tenantLineHandler() {
        return new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                Long shopId = TenantContext.getShopId();
                if (shopId == null) {
                    throw new TenantContextMissingException("商家租户上下文缺失：shopId 为空");
                }
                return new LongValue(shopId);
            }

            @Override
            public String getTenantIdColumn() {
                return "shop_id";
            }

            @Override
            public boolean ignoreTable(String tableName) {
                if (tableName == null) {
                    return true;
                }
                String normalized = tableName.replace("`", "").trim();
                if (!TENANT_TABLES.contains(normalized.toLowerCase())) {
                    return true;
                }
                TenantMode mode = TenantContext.mode();
                switch (mode) {
                    case MERCHANT:
                        return false;
                    case PLATFORM:
                    case PUBLIC_READONLY:
                        return true;
                    case NONE:
                    default:
                        throw new TenantContextMissingException(
                                "租户上下文缺失(mode=NONE)，拒绝访问租户表: " + normalized);
                }
            }
        };
    }
}
