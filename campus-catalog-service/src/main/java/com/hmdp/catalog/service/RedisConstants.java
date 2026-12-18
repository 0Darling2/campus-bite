package com.hmdp.catalog.service;

/**
 * catalog-service 用到的 Redis Key 常量（与旧单体、网关保持同一套 key 约定）。
 */
public final class RedisConstants {

    private RedisConstants() {
    }

    /** 档口详情逻辑过期缓存：cache:shop:{id} */
    public static final String CACHE_SHOP_KEY = "cache:shop:";
    /** 档口缓存逻辑过期时间（分钟） */
    public static final Long CACHE_SHOP_TTL = 30L;
    /** 档口缓存重建互斥锁：lock:shop:{id} */
    public static final String LOCK_SHOP_KEY = "lock:shop:";
    /** 热门档口 GEO：shop:geo:{typeId} */
    public static final String SHOP_GEO_KEY = "shop:geo:";
    /** 档口分类列表缓存（Redis List）：shop_type: */
    public static final String SHOP_TYPE_KEY = "shop_type:";
    /** 秒杀库存预扣：seckill:stock:{voucherId}（写方在 seckill-service，这里只读预览） */
    public static final String SECKILL_STOCK_KEY = "seckill:stock:";
    /** 秒杀已下单用户集合：seckill:order:{voucherId} */
    public static final String SECKILL_ORDER_KEY = "seckill:order:";
    /** 评价点赞 ZSet：blog:liked:{blogId} */
    public static final String BLOG_LIKED_KEY = "blog:liked:";

    /**
     * 菜品详情缓存：cache:dish:{dishId}（§8B.5）
     * 有值：JSON 字符串，TTL 30 分钟 + 随机 0~5 分钟；无此菜品：空字符串，TTL 2 分钟（防穿透）。
     */
    public static final String CACHE_DISH_KEY = "cache:dish:";
    /** 空值缓存 TTL（分钟），防缓存穿透 */
    public static final Long CACHE_NULL_TTL = 2L;
    /** 菜品有值缓存基础 TTL（分钟） */
    public static final Long CACHE_DISH_TTL_MINUTES = 30L;
    /** 默认分页条数 */
    public static final int DEFAULT_PAGE_SIZE = 5;
    /** 最大分页条数 */
    public static final int MAX_PAGE_SIZE = 10;
}
