package com.hmdp.user.service;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.user.dto.LoginFormDTO;
import com.hmdp.user.entity.User;
import com.hmdp.user.entity.UserInfo;
import com.hmdp.user.mapper.UserInfoMapper;
import com.hmdp.user.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 用户域核心实现。
 * <p>
 * Redis Key 约定（与旧单体保持一致，网关按同一前缀读取 token）：
 * <ul>
 *   <li>{@code login:code:{phone}}：验证码，TTL 2 分钟；</li>
 *   <li>{@code login:token:{token}}：登录态 Hash，字段 id/nickName/icon/role/shopId，TTL 30 分钟（网关访问时滑动续期）；</li>
 *   <li>{@code sign:{userId}:yyyyMM}：签到 BitMap，第 dayOfMonth-1 位表示当天是否签到。</li>
 * </ul>
 */
@Slf4j
@Service
public class UserServiceImpl implements UserService {

    /** 手机号格式（沿用旧项目规则） */
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "^1([38][0-9]|4[579]|5[0-3,5-9]|6[6]|7[0135678]|9[89])\\d{8}$");
    /** 新用户默认昵称前缀 */
    private static final String USER_NICK_NAME_PREFIX = "user_";

    private static final String LOGIN_CODE_KEY = "login:code:";
    private static final String LOGIN_USER_KEY = "login:token:";
    private static final String USER_SIGN_KEY = "sign:";

    /**
     * 验证码校验与删除的原子脚本：GET 与 DEL 分两步会被并发登录请求同时读到同一验证码，
     * 导致一个验证码换出多个 token；用 Lua 在 Redis 单线程内完成“比较成功才删除”，
     * 保证同一验证码最多被消费一次。返回值 1=校验通过并删除，0=不存在或不匹配。
     */
    private static final DefaultRedisScript<Long> VERIFY_AND_DELETE_CODE_SCRIPT;

    static {
        VERIFY_AND_DELETE_CODE_SCRIPT = new DefaultRedisScript<>();
        VERIFY_AND_DELETE_CODE_SCRIPT.setScriptText(
                "if redis.call('get', KEYS[1]) == ARGV[1] then "
                        + "return redis.call('del', KEYS[1]) else return 0 end");
        VERIFY_AND_DELETE_CODE_SCRIPT.setResultType(Long.class);
    }

    private final UserMapper userMapper;
    private final UserInfoMapper userInfoMapper;
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 是否在 dev 环境回显验证码（默认 true，便于联调/验收；生产 profile 必须设为 false）。
     */
    @Value("${campus.dev.return-code:true}")
    private boolean devReturnCode;

    public UserServiceImpl(UserMapper userMapper, UserInfoMapper userInfoMapper,
                           StringRedisTemplate stringRedisTemplate) {
        this.userMapper = userMapper;
        this.userInfoMapper = userInfoMapper;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public Result<String> sendCode(String phone) {
        // 1) 校验手机号
        if (isPhoneInvalid(phone)) {
            return Result.fail("手机号格式错误");
        }
        // 2) 生成 6 位验证码并写入 Redis（2 分钟有效）
        String code = RandomUtil.randomNumbers(6);
        stringRedisTemplate.opsForValue().set(LOGIN_CODE_KEY + phone, code, 2, TimeUnit.MINUTES);
        // 3) dev 开关控制是否回显；生产关闭后日志与响应都不出现验证码
        if (devReturnCode) {
            log.info("短信验证码发送成功（dev 回显）：{}", code);
            return Result.ok(code);
        }
        log.info("短信验证码已发送（验证码不落日志）");
        return Result.ok();
    }

    @Override
    public Result<String> login(LoginFormDTO form) {
        if (form == null || isPhoneInvalid(form.getPhone())) {
            return Result.fail("手机号格式错误");
        }
        String phone = form.getPhone();
        // 1) 校验并消费验证码：Lua 原子完成“比较 + 删除”，校验通过即作废，防止同一验证码重复登录
        String code = StrUtil.blankToDefault(form.getCode(), "");
        Long consumed = stringRedisTemplate.execute(VERIFY_AND_DELETE_CODE_SCRIPT,
                Collections.singletonList(LOGIN_CODE_KEY + phone), code);
        if (consumed == null || consumed != 1L) {
            return Result.fail("验证码不一致，请重新输入");
        }
        // 2) 按手机号查用户；不存在则自动注册（自动注册永远只产生 role=0 的学生）
        User user = userMapper.selectOne(new QueryWrapper<User>().eq("phone", phone));
        if (user == null) {
            user = createUserWithPhone(phone);
        }
        // 3) 生成 UUID token，把用户身份快照写入 Redis Hash
        String token = UUID.randomUUID().toString(true);
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        Map<String, String> hash = new HashMap<>();
        // 只写入非空字段：保留“旧 token 可能没有 role/shopId 字段”的兼容语义（网关按学生 0 处理）
        if (userDTO.getId() != null) {
            hash.put("id", userDTO.getId().toString());
        }
        if (userDTO.getNickName() != null) {
            hash.put("nickName", userDTO.getNickName());
        }
        if (userDTO.getIcon() != null) {
            hash.put("icon", userDTO.getIcon());
        }
        if (userDTO.getRole() != null) {
            hash.put("role", userDTO.getRole().toString());
        }
        if (userDTO.getShopId() != null) {
            hash.put("shopId", userDTO.getShopId().toString());
        }
        String tokenKey = LOGIN_USER_KEY + token;
        stringRedisTemplate.opsForHash().putAll(tokenKey, hash);
        stringRedisTemplate.expire(tokenKey, 30, TimeUnit.MINUTES);
        return Result.ok(token);
    }

    @Override
    public Result<Void> logout(String token) {
        if (StrUtil.isNotBlank(token)) {
            // 删除 Redis 中的登录态，网关下一次校验就查不到该 token，从而实现“登出立即失效”
            Boolean deleted = stringRedisTemplate.delete(LOGIN_USER_KEY + token.trim());
            log.info("logout 删除登录态 token: {}", Boolean.TRUE.equals(deleted));
        }
        return Result.ok();
    }

    @Override
    public Result<Void> sign(Long userId) {
        if (userId == null) {
            return Result.fail("未登录");
        }
        LocalDateTime now = LocalDateTime.now();
        // 每个月一个 BitMap key：sign:{userId}:yyyyMM
        String key = USER_SIGN_KEY + userId + now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        // 当月第几天对应 bit 下标（从 0 开始）
        int dayOfMonth = now.getDayOfMonth();
        stringRedisTemplate.opsForValue().setBit(key, dayOfMonth - 1, true);
        return Result.ok();
    }

    @Override
    public Result<Integer> signCount(Long userId) {
        if (userId == null) {
            return Result.ok(0);
        }
        LocalDateTime now = LocalDateTime.now();
        String key = USER_SIGN_KEY + userId + now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        int dayOfMonth = now.getDayOfMonth();
        // 取出本月 1 号到今天的所有签到位，拼成一个十进制数
        List<Long> result = stringRedisTemplate.opsForValue()
                .bitField(key, BitFieldSubCommands.create()
                        .get(BitFieldSubCommands.BitFieldType.unsigned(dayOfMonth)).valueAt(0));
        if (result == null || result.isEmpty() || result.get(0) == null || result.get(0) == 0) {
            return Result.ok(0);
        }
        long num = result.get(0);
        // 从最低位（今天）开始连续数 1，遇到 0 即中断
        int count = 0;
        while ((num & 1L) == 1L) {
            count++;
            num >>>= 1;
        }
        return Result.ok(count);
    }

    @Override
    public Result<UserInfo> info(Long userId) {
        if (userId == null) {
            return Result.ok();
        }
        return Result.ok(userInfoMapper.selectById(userId));
    }

    /** 自动注册：只设置手机号 + 随机昵称，role 由数据库默认值 0（学生）决定。 */
    private User createUserWithPhone(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        userMapper.insert(user);
        return user;
    }

    private boolean isPhoneInvalid(String phone) {
        return StrUtil.isBlank(phone) || !PHONE_PATTERN.matcher(phone).matches();
    }
}
