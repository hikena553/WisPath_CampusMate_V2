package com.mian02.campus.module.career.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 智能投递任务：保存安全节奏配置与运行进度（人工确认后才会创建） */
@Data
@TableName("career_delivery_tasks")
public class CareerDeliveryTask {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Integer userId;
    private Integer resumeId;
    private String resumeFilename;
    private String keyword;
    private String city;
    private Integer platformId;
    private String platformName;
    private String speedPreset;
    private Integer intervalMinSec;
    private Integer intervalMaxSec;
    private Integer roundSize;
    private Integer roundGapSec;
    private Integer dailyLimit;
    private Integer targetCount;
    private String timeStart;
    private String timeEnd;
    private Integer browseBeforeSend;
    private Integer randomRestPct;
    private String greetingTemplate;
    private String status;
    private Integer totalCount;
    private Integer deliveredCount;
    private Integer failedCount;
    private Integer backoffLevel;
    private String lastError;
    private LocalDateTime nextRunAt;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
