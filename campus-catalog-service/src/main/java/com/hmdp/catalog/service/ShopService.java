package com.hmdp.catalog.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.catalog.entity.Shop;
import com.hmdp.catalog.mapper.ShopMapper;
import com.hmdp.common.api.Result;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 档口（旧 Shop）查询：详情走逻辑过期缓存（防击穿），列表支持按分类分页与 GEO 附近查询。
 */
@Service
public class ShopService {

    private final ShopMapper shopMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final CacheClient cacheClient;

    public ShopService(ShopMapper shopMapper, StringRedisTemplate stringRedisTemplate, CacheClient cacheClient) {
        this.shopMapper = shopMapper;
        this.stringRedisTemplate = stringRedisTemplate;
        this.cacheClient = cacheClient;
    }

    public Shop getById(Long id) {
        return shopMapper.selectById(id);
    }

    /** 档口详情：先查逻辑过期缓存；缓存未预热时由上层回源 DB 兜底。 */
    public Result<Shop> queryById(Long id) {
        Shop shop = cacheClient.queryWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY, id, Shop.class,
                shopMapper::selectById, RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
        if (shop == null) {
            return Result.fail("店铺不存在！");
        }
        return Result.ok(shop);
    }

    /** 按档口分类分页；带 x/y 坐标时优先从 Redis GEO 中按距离取，再回表查详情。 */
    public Result<List<Shop>> queryShopByType(Integer typeId, Integer current, Double x, Double y) {
        if (x == null || y == null) {
            Page<Shop> page = shopMapper.selectPage(
                    new Page<>(current == null ? 1 : current, RedisConstants.DEFAULT_PAGE_SIZE),
                    new QueryWrapper<Shop>().eq("type_id", typeId).orderByAsc("id"));
            return Result.ok(page.getRecords(), page.getTotal());
        }
        int from = (current - 1) * RedisConstants.DEFAULT_PAGE_SIZE;
        int end = current * RedisConstants.DEFAULT_PAGE_SIZE;
        String key = RedisConstants.SHOP_GEO_KEY + typeId;
        GeoResults<RedisGeoCommands.GeoLocation<String>> results;
        try {
            results = stringRedisTemplate.opsForGeo().search(
                    key,
                    GeoReference.fromCoordinate(x, y),
                    new Distance(5000),
                    RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().limit(end));
        } catch (Exception e) {
            // GEO 缓存未初始化/不可用时降级为空列表
            return Result.ok(Collections.emptyList());
        }
        if (results == null) {
            return Result.ok(Collections.emptyList());
        }
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> list = results.getContent();
        if (list.size() <= from) {
            return Result.ok(Collections.emptyList());
        }
        List<Long> ids = new ArrayList<>();
        Map<String, Distance> distanceMap = new HashMap<>();
        for (int i = from; i < list.size(); i++) {
            GeoResult<RedisGeoCommands.GeoLocation<String>> item = list.get(i);
            String shopIdStr = item.getContent().getName();
            ids.add(Long.valueOf(shopIdStr));
            distanceMap.put(shopIdStr, item.getDistance());
        }
        if (ids.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        // 用 FIELD 保持与距离排序一致（同库同 schema，允许）
        String idStr = StrUtil.join(",", ids);
        List<Shop> shops = shopMapper.selectList(new QueryWrapper<Shop>()
                .in("id", ids).last("order by field(id," + idStr + ")"));
        for (Shop shop : shops) {
            Distance d = distanceMap.get(shop.getId().toString());
            if (d != null) {
                shop.setDistance(d.getValue());
            }
        }
        return Result.ok(shops);
    }

    /** 按名称模糊搜索档口（分页）。 */
    public Page<Shop> search(String keyword, Integer current) {
        QueryWrapper<Shop> wrapper = new QueryWrapper<>();
        if (StrUtil.isNotBlank(keyword)) {
            wrapper.like("name", keyword);
        }
        wrapper.orderByAsc("id");
        return shopMapper.selectPage(
                new Page<>(current == null ? 1 : current, RedisConstants.MAX_PAGE_SIZE), wrapper);
    }
}
