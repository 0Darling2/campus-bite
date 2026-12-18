package com.hmdp.gateway.config;

import com.hmdp.gateway.support.RateLimitRule;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 网关粗粒度限流配额（campus.rate-limit.*）。服务层 @RateLimit 在后续阶段补充业务细粒度配额。
 */
@Component
@ConfigurationProperties(prefix = "campus.rate-limit")
public class RateLimitProperties {
    private boolean enabled = true;
    private int codeLimit = 5;
    private long codeWindowSeconds = 60;
    private int loginLimit = 10;
    private long loginWindowSeconds = 60;
    private int seckillLimit = 5;
    private long seckillWindowSeconds = 1;
    private int orderLimit = 20;
    private long orderWindowSeconds = 60;

    public RateLimitRule.QuotaConfig toQuotaConfig() {
        RateLimitRule.QuotaConfig c = new RateLimitRule.QuotaConfig();
        c.enabled = enabled;
        c.codeLimit = codeLimit;
        c.codeWindowSeconds = codeWindowSeconds;
        c.loginLimit = loginLimit;
        c.loginWindowSeconds = loginWindowSeconds;
        c.seckillLimit = seckillLimit;
        c.seckillWindowSeconds = seckillWindowSeconds;
        c.orderLimit = orderLimit;
        c.orderWindowSeconds = orderWindowSeconds;
        return c;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getCodeLimit() {
        return codeLimit;
    }

    public void setCodeLimit(int codeLimit) {
        this.codeLimit = codeLimit;
    }

    public long getCodeWindowSeconds() {
        return codeWindowSeconds;
    }

    public void setCodeWindowSeconds(long codeWindowSeconds) {
        this.codeWindowSeconds = codeWindowSeconds;
    }

    public int getLoginLimit() {
        return loginLimit;
    }

    public void setLoginLimit(int loginLimit) {
        this.loginLimit = loginLimit;
    }

    public long getLoginWindowSeconds() {
        return loginWindowSeconds;
    }

    public void setLoginWindowSeconds(long loginWindowSeconds) {
        this.loginWindowSeconds = loginWindowSeconds;
    }

    public int getSeckillLimit() {
        return seckillLimit;
    }

    public void setSeckillLimit(int seckillLimit) {
        this.seckillLimit = seckillLimit;
    }

    public long getSeckillWindowSeconds() {
        return seckillWindowSeconds;
    }

    public void setSeckillWindowSeconds(long seckillWindowSeconds) {
        this.seckillWindowSeconds = seckillWindowSeconds;
    }

    public int getOrderLimit() {
        return orderLimit;
    }

    public void setOrderLimit(int orderLimit) {
        this.orderLimit = orderLimit;
    }

    public long getOrderWindowSeconds() {
        return orderWindowSeconds;
    }

    public void setOrderWindowSeconds(long orderWindowSeconds) {
        this.orderWindowSeconds = orderWindowSeconds;
    }
}
