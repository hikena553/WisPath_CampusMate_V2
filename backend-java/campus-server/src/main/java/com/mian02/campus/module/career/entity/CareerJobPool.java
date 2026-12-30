package com.mian02.campus.module.career.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 智能投递岗位池（BossHunter 式岗位采集 + 两阶段评分结果） */
@Data
@TableName("career_job_pool")
public class CareerJobPool {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Integer userId;
    private Integer platformId;
    private String platformName;
    private String jobKey;
    private String jobTitle;
    private String company;
    private String city;
    private String salary;
    private String jobUrl;
    private String jdText;
    private String source;
    private String sourceName;
    private Integer prefilterScore;
    private Integer matchScore;
    private String scoreReason;
    private String greeting;
    private String status;
    private Long taskId;
    private LocalDateTime deliveredAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
