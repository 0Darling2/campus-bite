package com.hmdp.user.controller;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.user.entity.User;
import com.hmdp.user.mapper.UserMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内部接口（/internal/**）：只给其他服务调用，网关不会路由外部请求到这里。
 * 访问控制由 InternalTokenInterceptor 校验 X-Internal-Token 完成。
 */
@RestController
@RequestMapping("/internal/user")
public class InternalUserController {

    private final UserMapper userMapper;

    public InternalUserController(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    /**
     * D5 管理端看板统计（admin-service BFF 内部调用）：
     * 只返回聚合数字，不返回任何手机号/密码等敏感字段。
     */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        Map<String, Object> data = new LinkedHashMap<>();
        long students = countRole(0);
        long merchants = countRole(1);
        long admins = countRole(2);
        data.put("students", students);
        data.put("merchants", merchants);
        data.put("admins", admins);
        data.put("totalUsers", students + merchants + admins);
        return Result.ok(data);
    }

    private long countRole(int role) {
        Integer c = userMapper.selectCount(new QueryWrapper<User>().eq("role", role));
        return c == null ? 0L : c.longValue();
    }

    /**
     * 批量查询用户最小信息（catalog-service 组装热门评价的作者昵称/头像时使用）。
     * 返回字段只包含公开信息，不包含手机号/密码。
     */
    @GetMapping("/batch")
    public Result<List<UserDTO>> batch(@RequestParam("ids") String ids) {
        if (StrUtil.isBlank(ids)) {
            return Result.ok(new ArrayList<>());
        }
        List<Long> idList = new ArrayList<>();
        for (String part : ids.split(",")) {
            String s = part.trim();
            if (s.isEmpty()) {
                continue;
            }
            try {
                idList.add(Long.valueOf(s));
            } catch (NumberFormatException ignored) {
                // 忽略非法 id
            }
            if (idList.size() >= 200) {
                break;
            }
        }
        if (idList.isEmpty()) {
            return Result.ok(new ArrayList<>());
        }
        List<User> users = userMapper.selectBatchIds(idList);
        List<UserDTO> result = new ArrayList<>();
        for (User u : users) {
            UserDTO dto = new UserDTO();
            dto.setId(u.getId());
            dto.setNickName(u.getNickName());
            dto.setIcon(u.getIcon());
            dto.setRole(u.getRole());
            dto.setShopId(u.getShopId());
            result.add(dto);
        }
        return Result.ok(result);
    }
}
