package com.mian02.campus.module.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** AI 服务商配置档（Flyway V2 建表，类 ccswitch：可配置多套官方/兼容 API 并切换） */
@Data
@TableName("ai_provider_profiles")
public class AiProviderProfile {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("name")
    private String name;

    /** OPENAI_COMPATIBLE / DASHSCOPE / ANTHROPIC */
    @TableField("protocol")
    private String protocol;

    @TableField("base_url")
    private String baseUrl;

    /** enc:v1: Fernet 密文 */
    @TableField("api_key_enc")
    private String apiKeyEnc;

    @TableField("chat_model")
    private String chatModel;

    @TableField("embedding_model")
    private String embeddingModel;

    @TableField("vision_model")
    private String visionModel;

    @TableField("asr_model")
    private String asrModel;

    @TableField("tts_model")
    private String ttsModel;

    @TableField("image_model")
    private String imageModel;

    @TableField("extra_json")
    private String extraJson;

    @TableField("enabled")
    private Boolean enabled;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField(value = "created_at", fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(value = "updated_at", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
