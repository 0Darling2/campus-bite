package com.hmdp.user;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.hmdp.common.api.Result;
import com.hmdp.user.dto.LoginFormDTO;
import com.hmdp.user.entity.User;
import com.hmdp.user.mapper.UserInfoMapper;
import com.hmdp.user.mapper.UserMapper;
import com.hmdp.user.service.UserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 用户域核心逻辑单测（不启动 Spring 容器，全部 Mock 外部依赖）：
 * 验证手机号校验、验证码校验、验证码回显开关、登录写 Redis 登录态 Hash。
 */
class UserServiceImplTest {

    private UserMapper userMapper;
    private UserInfoMapper userInfoMapper;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private HashOperations<String, Object, Object> hashOps;
    private UserServiceImpl userService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        userMapper = Mockito.mock(UserMapper.class);
        userInfoMapper = Mockito.mock(UserInfoMapper.class);
        redisTemplate = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        hashOps = Mockito.mock(HashOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        userService = new UserServiceImpl(userMapper, userInfoMapper, redisTemplate);
        ReflectionTestUtils.setField(userService, "devReturnCode", true);
    }

    @Test
    void sendCodeRejectsInvalidPhoneWithoutTouchingRedis() {
        Result<String> result = userService.sendCode("12345");
        assertFalse(result.getSuccess());
        assertEquals("手机号格式错误", result.getErrorMsg());
        verifyNoInteractions(valueOps);
    }

    @Test
    void sendCodeReturnsCodeInDevMode() {
        Result<String> result = userService.sendCode("13800138002");
        assertTrue(result.getSuccess());
        assertNotNull(result.getData());
        assertEquals(6, result.getData().length());
        verify(valueOps).set(eq("login:code:13800138002"), eq(result.getData()), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void sendCodeHidesCodeWhenDevSwitchOff() {
        ReflectionTestUtils.setField(userService, "devReturnCode", false);
        Result<String> result = userService.sendCode("13800138002");
        assertTrue(result.getSuccess());
        assertNull(result.getData());
        verify(valueOps).set(eq("login:code:13800138002"), anyString(), eq(2L), eq(TimeUnit.MINUTES));
    }

    @Test
    void loginRejectsWrongCode() {
        when(valueOps.get("login:code:13800138002")).thenReturn("111111");
        LoginFormDTO form = new LoginFormDTO();
        form.setPhone("13800138002");
        form.setCode("222222");
        Result<String> result = userService.login(form);
        assertFalse(result.getSuccess());
        assertEquals("验证码不一致，请重新输入", result.getErrorMsg());
        verifyNoInteractions(hashOps);
    }

    @Test
    void loginWritesTokenHashWithRoleAndShopId() {
        when(valueOps.get("login:code:13900000001")).thenReturn("123456");
        User merchant = new User();
        merchant.setId(1012L);
        merchant.setPhone("13900000001");
        merchant.setNickName("商家A");
        merchant.setIcon("");
        merchant.setRole(1);
        merchant.setShopId(1L);
        when(userMapper.selectOne(any(Wrapper.class))).thenReturn(merchant);

        LoginFormDTO form = new LoginFormDTO();
        form.setPhone("13900000001");
        form.setCode("123456");
        Result<String> result = userService.login(form);
        assertTrue(result.getSuccess());
        String token = result.getData();
        assertNotNull(token);
        assertEquals(32, token.length());

        verify(hashOps).putAll(eq("login:token:" + token), argThat((Map<Object, Object> map) ->
                "1012".equals(map.get("id"))
                        && "1".equals(map.get("role"))
                        && "1".equals(map.get("shopId"))
                        && "商家A".equals(map.get("nickName"))));
        verify(redisTemplate).expire("login:token:" + token, 30, TimeUnit.MINUTES);
    }

    @Test
    void loginAutoRegistersStudentWhenPhoneNotExists() {
        when(valueOps.get("login:code:13600000001")).thenReturn("654321");
        when(userMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(userMapper.insert(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(2000L);
            u.setRole(0);
            u.setIcon("");
            return 1;
        });

        LoginFormDTO form = new LoginFormDTO();
        form.setPhone("13600000001");
        form.setCode("654321");
        Result<String> result = userService.login(form);
        assertTrue(result.getSuccess());
        verify(userMapper).insert(any(User.class));
        verify(hashOps).putAll(anyString(), argThat((Map<Object, Object> map) ->
                "2000".equals(map.get("id")) && "0".equals(map.get("role")) && !map.containsKey("shopId")));
    }

    @Test
    void logoutDeletesRedisToken() {
        when(redisTemplate.delete("login:token:abc")).thenReturn(true);
        Result<Void> result = userService.logout("abc");
        assertTrue(result.getSuccess());
        verify(redisTemplate).delete("login:token:abc");
    }

    @Test
    void logoutWithBlankTokenDoesNothing() {
        userService.logout("  ");
        verify(redisTemplate, never()).delete(anyString());
    }
}
