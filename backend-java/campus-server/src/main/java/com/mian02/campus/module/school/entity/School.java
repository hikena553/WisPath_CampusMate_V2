package com.mian02.campus.module.school.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** School 表（阶段三新增，来源：backend/app/models/school.py） */
@Data
@TableName("schools")
public class School {

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /** 学校名称 */
    @TableField("name")
    private String name;

    /** 学校代码（唯一，小写字母数字） */
    @TableField("code")
    private String code;

    @TableField("province")
    private String province;

    @TableField("city")
    private String city;

    /** active / disabled */
    @TableField("status")
    private String status;

    /** 内置学校：不可删除、不可停用 */
    @TableField("is_builtin")
    private Boolean isBuiltin;

    @TableField("sort_order")
    private Integer sortOrder;

    /** 学校官网首页 URL（通用资讯解析入口） */
    @TableField("website_url")
    private String websiteUrl;

    /** 学校资讯/公告列表页 URL，空则直抓首页 */
    @TableField("news_url")
    private String newsUrl;

    @TableField(value = "created_at", fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(value = "updated_at", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
