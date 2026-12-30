package com.mian02.campus.module.plan.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 学生每日达标记录（daily_achievements） */
@Data
@TableName("daily_achievements")
public class DailyAchievement {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private Integer userId;

    @TableField("stat_date")
    private LocalDate statDate;

    @TableField("score")
    private Integer score;

    @TableField("status")
    private String status;

    @TableField("focus_minutes")
    private Integer focusMinutes;

    @TableField("tasks_total")
    private Integer tasksTotal;

    @TableField("tasks_done")
    private Integer tasksDone;

    @TableField("mood_recorded")
    private Boolean moodRecorded;

    @TableField("course_count")
    private Integer courseCount;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
