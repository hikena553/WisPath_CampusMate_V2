package com.mian02.campus.module.career.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 智能投递运行日志（工作台「日志」页实时展示） */
@Data
@TableName("career_delivery_logs")
public class CareerDeliveryLog {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private Long taskId;
    private Integer userId;
    private String level;
    private String message;
    private LocalDateTime createdAt;
}
