package com.hmdp.catalog.config;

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
 * MyBatis-Plus 配置：分页插件 + 租户插件（fail-closed）。
 * <p>
 * 租户表清单：tb_dish（菜品）与 tb_stock_reservation（D3 新增的普通单库存预占，带 shop_id）；
 * 后续加入带 shop_id 的业务表必须同步加到这里。
 * 关键安全点：租户上下文为 NONE（没经过 RoleAuthInterceptor 显式声明）时，
 * 访问租户表直接抛 TenantContextMissingException，而不是“忽略过滤查全平台”。
 */
@Configuration
public class MybatisConfig {

    /** 租户表（带 shop_id 列、必须按商家隔离的表） */
    private static final Set<String> TENANT_TABLES = new HashSet<>(Arrays.asList(
            "tb_dish",
            "tb_stock_reservation"
    ));

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(tenantLineHandler()));
        // 分页插件必须放在最后
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }

    /** 包级可见，便于 MybatisConfigTest 直接断言四种租户模式的行为。 */
    static TenantLineHandler tenantLineHandler() {
        return new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                Long shopId = TenantContext.getShopId();
                if (shopId == null) {
                    // 只有 MERCHANT 模式会走到这里；shopId 为空说明上下文异常，拒绝而不是拼 -1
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
                // 非租户表（tb_shop/tb_voucher 等）不做租户过滤
                if (!TENANT_TABLES.contains(normalized.toLowerCase())) {
                    return true;
                }
                TenantMode mode = TenantContext.mode();
                switch (mode) {
                    case MERCHANT:
                        // 商家视角：不忽略 → 插件自动追加 shop_id = 当前商家 shopId
                        return false;
                    case PLATFORM:
                    case PUBLIC_READONLY:
                        // 管理员看全量 / 学生跨档口只读，都是显式声明的模式，允许跳过过滤
                        return true;
                    case NONE:
                    default:
                        // fail-closed：未声明上下文时绝不访问租户表
                        throw new TenantContextMissingException(
                                "租户上下文缺失(mode=NONE)，拒绝访问租户表: " + normalized);
                }
            }
        };
    }
}
