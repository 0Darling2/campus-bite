package com.hmdp.catalog.service;

import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.catalog.entity.ShopType;
import com.hmdp.catalog.mapper.ShopTypeMapper;
import com.hmdp.common.api.Result;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 档口分类：列表基本不变，用 Redis List（shop_type:）缓存；缓存未命中时查库并回填。
 */
@Service
public class ShopTypeService {

    private final ShopTypeMapper shopTypeMapper;
    private final StringRedisTemplate stringRedisTemplate;

    public ShopTypeService(ShopTypeMapper shopTypeMapper, StringRedisTemplate stringRedisTemplate) {
        this.shopTypeMapper = shopTypeMapper;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public ShopType getById(Long id) {
        return shopTypeMapper.selectById(id);
    }

    public List<ShopType> listAllSorted() {
        return shopTypeMapper.selectList(new QueryWrapper<ShopType>().orderByAsc("sort"));
    }

    public Result<List<ShopType>> querySort() {
        List<String> cached;
        try {
            cached = stringRedisTemplate.opsForList().range(RedisConstants.SHOP_TYPE_KEY, 0, -1);
        } catch (Exception e) {
            cached = null;
        }
        if (cached != null && !cached.isEmpty()) {
            List<ShopType> types = new ArrayList<>();
            for (String json : cached) {
                types.add(JSONUtil.toBean(json, ShopType.class));
            }
            return Result.ok(types);
        }
        List<ShopType> types = listAllSorted();
        if (types == null || types.isEmpty()) {
            return Result.fail("没有分类数据");
        }
        try {
            for (ShopType type : types) {
                stringRedisTemplate.opsForList().rightPush(RedisConstants.SHOP_TYPE_KEY, JSONUtil.toJsonStr(type));
            }
        } catch (Exception ignored) {
            // 缓存回填失败不影响本次返回
        }
        return Result.ok(types);
    }
}
