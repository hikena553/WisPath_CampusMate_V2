package com.mian02.campus.module.career.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 智能投递任务明细：每个岗位一条，按 order_no 顺序执行 */
@Data
@TableName("career_delivery_items")
public class CareerDeliveryItem {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long taskId;
    private Integer userId;
    private Long poolId;
    private Integer platformId;
    private String platformName;
    private String jobKey;
    private String jobTitle;
    private String company;
    private String city;
    private String salary;
    private String jobUrl;
    private Integer matchScore;
    private String greeting;
    private String status;
    private Integer orderNo;
    private Integer attempts;
    private String error;
    private LocalDateTime executedAt;
    private Integer applicationId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
