package com.mian02.campus.module.plan.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 工作流画布依赖边 */
@Data
@TableName("plan_workflow_edges")
public class PlanWorkflowEdge {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("student_id")
    private Integer studentId;

    @TableField("plan_id")
    private Integer planId;

    @TableField("from_task_id")
    private Integer fromTaskId;

    @TableField("to_task_id")
    private Integer toTaskId;

    @TableField("created_at")
    private LocalDateTime createdAt;
}
