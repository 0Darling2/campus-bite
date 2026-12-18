package com.hmdp.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 档口实体（表 tb_shop，位于 campus_catalog schema）。
 * 字段沿用旧“商铺”表结构，area=所在食堂，address=窗口位置。
 */
@Data
@TableName("tb_shop")
public class Shop implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private String name;
    /** 档口分类 ID（对应 tb_shop_type.id） */
    private Long typeId;
    /** 图片，多张以逗号分隔 */
    private String images;
    /** 所在食堂，如 一食堂/二食堂 */
    private String area;
    /** 具体窗口位置 */
    private String address;
    private Double x;
    private Double y;
    private Long avgPrice;
    private Integer sold;
    private Integer comments;
    /** 评分 ×10 保存，避免小数 */
    private Integer score;
    private String openHours;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 附近档口查询时临时填充的距离，不是数据库列 */
    @TableField(exist = false)
    private Double distance;
}
