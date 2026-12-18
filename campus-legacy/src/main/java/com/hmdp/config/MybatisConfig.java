package com.hmdp.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.hmdp.common.tenant.TenantContextMissingException;
import com.hmdp.common.tenant.TenantMode;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

@Configuration
public class MybatisConfig {

    /**
     * 租户表清单：后续新增带 shop_id 的表必须同步加入（见设计文档 §5.3）。
     */
    private static final Set<String> TENANT_TABLES = new HashSet<>(Arrays.asList(
            "tb_dish"
    ));

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(tenantLineHandler()));
        // 分页插件必须放最后
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }

    /**
     * 租户处理器（包级可见便于单元测试）：fail-closed 四模式。
     */
    static TenantLineHandler tenantLineHandler() {
        return new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                Long shopId = TenantContext.getShopId();
                if (shopId == null) {
                    // 正常情况下只有 MERCHANT 模式会走到这里；为空说明上下文异常，拒绝而不是拼 -1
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
                    // 非租户表（tb_user/tb_shop 等）不受商家租户过滤影响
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
                        // fail-closed：绝不允许上下文缺失时查/改租户表
                        throw new TenantContextMissingException(
                                "租户上下文缺失(mode=NONE)，拒绝访问租户表: " + normalized);
                }
            }
        };
    }
}
