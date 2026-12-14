package com.mian02.campus.module.ai.dto;

import lombok.Data;

/** AI 服务商配置档创建/更新请求（api_key 明文；更新时留空或传掩码表示不改） */
@Data
public class ProviderProfileRequest {

    private String name;
    private String protocol = "OPENAI_COMPATIBLE";
    private String baseUrl;
    private String apiKey;
    private String chatModel;
    private String embeddingModel;
    private String visionModel;
    private String asrModel;
    private String ttsModel;
    private String imageModel;
    private String extraJson;
    private Boolean enabled;
    private Integer sortOrder;
}
