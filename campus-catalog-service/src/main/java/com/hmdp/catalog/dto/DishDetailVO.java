package com.hmdp.catalog.dto;

import cn.hutool.core.util.StrUtil;
import com.hmdp.catalog.entity.Dish;
import lombok.Data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 学生侧菜品详情视图对象（/campus/dish/{id} 返回）。
 * 数据库里 allergens/mealPeriod 是逗号分隔字符串，这里转换成数组，前端不用再拆分。
 */
@Data
public class DishDetailVO {

    private Long dishId;
    private Long stallId;
    private String name;
    /** 价格（分） */
    private Long price;
    private Integer categoryId;
    private Integer spicyLevel;
    private Integer isHalal;
    private List<String> allergens;
    private String ingredients;
    private List<String> mealPeriod;
    private String description;
    private Integer stock;
    private Integer status;

    /** 把 Dish 实体转换成 VO（字段名换成校园领域语义：dishId/stallId）。 */
    public static DishDetailVO from(Dish dish) {
        if (dish == null) {
            return null;
        }
        DishDetailVO vo = new DishDetailVO();
        vo.setDishId(dish.getId());
        vo.setStallId(dish.getShopId());
        vo.setName(dish.getName());
        vo.setPrice(dish.getPrice());
        vo.setCategoryId(dish.getCategoryId());
        vo.setSpicyLevel(dish.getSpicyLevel());
        vo.setIsHalal(dish.getIsHalal());
        vo.setAllergens(splitCsv(dish.getAllergens()));
        vo.setIngredients(dish.getIngredients());
        vo.setMealPeriod(splitCsv(dish.getMealPeriod()));
        vo.setDescription(dish.getDescription());
        vo.setStock(dish.getStock());
        vo.setStatus(dish.getStatus());
        return vo;
    }

    private static List<String> splitCsv(String csv) {
        if (StrUtil.isBlank(csv)) {
            return Collections.emptyList();
        }
        List<String> list = new ArrayList<>();
        for (String part : csv.split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                list.add(s);
            }
        }
        return list;
    }
}
