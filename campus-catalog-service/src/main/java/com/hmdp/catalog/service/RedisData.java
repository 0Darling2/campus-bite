package com.hmdp.catalog.service;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 逻辑过期缓存的包装结构：data 是真正的业务对象，expireTime 是判断是否该异步重建的时间点。
 */
@Data
public class RedisData {
    private LocalDateTime expireTime;
    private Object data;
}
