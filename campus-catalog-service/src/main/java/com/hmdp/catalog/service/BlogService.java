package com.hmdp.catalog.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.catalog.client.UserClient;
import com.hmdp.catalog.entity.Blog;
import com.hmdp.catalog.mapper.BlogMapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 探店评价查询（D2 只迁移热门评价只读；评价发布/点赞/Feed 流仍留在 legacy，D5 再收尾）。
 * 作者信息通过 user-service 内部接口批量获取，避免跨 schema JOIN。
 */
@Service
public class BlogService {

    private final BlogMapper blogMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final UserClient userClient;

    public BlogService(BlogMapper blogMapper, StringRedisTemplate stringRedisTemplate, UserClient userClient) {
        this.blogMapper = blogMapper;
        this.stringRedisTemplate = stringRedisTemplate;
        this.userClient = userClient;
    }

    /** 热门评价：按点赞数倒序分页，补齐作者昵称/头像以及“当前用户是否已点赞”。 */
    public Result<List<Blog>> queryHotBlog(Integer current) {
        Page<Blog> page = blogMapper.selectPage(
                new Page<>(current == null ? 1 : current, RedisConstants.MAX_PAGE_SIZE),
                new QueryWrapper<Blog>().orderByDesc("liked").orderByDesc("id"));
        List<Blog> records = page.getRecords();
        if (records == null || records.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        // 1) 收集作者 id，批量查用户（跨服务内部接口，失败降级为空 Map）
        Set<Long> userIds = new LinkedHashSet<>();
        for (Blog blog : records) {
            if (blog.getUserId() != null) {
                userIds.add(blog.getUserId());
            }
        }
        Map<Long, UserDTO> userMap = userClient.batchUsers(new ArrayList<>(userIds));
        for (Blog blog : records) {
            UserDTO author = userMap.get(blog.getUserId());
            if (author != null) {
                blog.setName(author.getNickName());
                blog.setIcon(author.getIcon());
            }
            fillLiked(blog);
        }
        return Result.ok(records);
    }

    /** 查询当前登录用户是否点过赞（未登录直接跳过）。 */
    private void fillLiked(Blog blog) {
        UserDTO user = UserHolder.getUser();
        if (user == null || user.getId() == null) {
            return;
        }
        try {
            Double score = stringRedisTemplate.opsForZSet()
                    .score(RedisConstants.BLOG_LIKED_KEY + blog.getId(), user.getId().toString());
            blog.setIsLike(score != null);
        } catch (Exception ignored) {
            // Redis 异常不影响列表展示
        }
    }
}
