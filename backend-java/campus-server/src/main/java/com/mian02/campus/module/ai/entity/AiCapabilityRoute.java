package com.mian02.campus.module.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** AI 能力路由：CHAT / EMBEDDING / VISION / ASR / TTS / IMAGE → 命中配置档（优先级高者生效） */
@Data
@TableName("ai_capability_routes")
public class AiCapabilityRoute {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("capability")
    private String capability;

    @TableField("profile_id")
    private Long profileId;

    @TableField("priority")
    private Integer priority;

    @TableField(value = "created_at", fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
