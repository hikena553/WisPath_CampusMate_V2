package com.mian02.campus.module.plan.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 工作流画布节点坐标（主数据仍在 plan_tasks） */
@Data
@TableName("plan_workflow_nodes")
public class PlanWorkflowNode {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("student_id")
    private Integer studentId;

    @TableField("plan_id")
    private Integer planId;

    @TableField("task_id")
    private Integer taskId;

    @TableField("pos_x")
    private Integer posX;

    @TableField("pos_y")
    private Integer posY;

    @TableField("parent_id")
    private Integer parentId;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
