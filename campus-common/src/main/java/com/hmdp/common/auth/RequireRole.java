package com.hmdp.common.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口角色要求：0 学生 / 1 商家 / 2 管理员。
 * value 为空表示"登录即可，不限角色"。
 * 方法上的注解优先于类上的注解；未标注时由拦截器按路径做兜底校验。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface RequireRole {
    int[] value() default {};
}
