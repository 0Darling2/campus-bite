package com.hmdp.campus.dto;

import lombok.Data;

import java.util.List;

/**
 * 校园点餐平台 · 档口视图对象
 * 对应领域概念：食堂档口（原商铺 Shop 换皮）
 */
@Data
public class CampusStallVO {
    private Long stallId;
    private String stallName;
    private Long categoryId;
    private String categoryName;
    private List<String> images;
    /** 所在食堂，如 一食堂 / 二食堂 */
    private String cafeteria;
    /** 具体窗口位置 */
    private String windowNo;
    private Long avgPrice;
    private Integer sold;
    private Integer commentCount;
    /** 评分，1~5 分 */
    private Double score;
    private String openHours;
    private Double distance;
}
