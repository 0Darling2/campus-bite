package com.hmdp.catalog.dto;

import lombok.Data;

import java.util.List;

/**
 * 校园点餐 · 档口视图对象（把旧“商铺 Shop”字段翻译成档口语义）。
 */
@Data
public class CampusStallVO {
    private Long stallId;
    private String stallName;
    private Long categoryId;
    private String categoryName;
    private List<String> images;
    /** 所在食堂 */
    private String cafeteria;
    /** 窗口位置 */
    private String windowNo;
    private Long avgPrice;
    private Integer sold;
    private Integer commentCount;
    /** 评分 1~5 */
    private Double score;
    private String openHours;
    private Double distance;
}
