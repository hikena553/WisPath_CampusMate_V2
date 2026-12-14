package com.mian02.campus.module.ai.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 服务商配置档对外输出（API Key 只返回掩码与是否已配置） */
@Data
public class ProviderProfileOut {

    private Long id;
    private String name;
    private String protocol;
    private String baseUrl;
    private String apiKeyMasked;
    private Boolean hasApiKey;
    private String chatModel;
    private String embeddingModel;
    private String visionModel;
    private String asrModel;
    private String ttsModel;
    private String imageModel;
    private String extraJson;
    private Boolean enabled;
    private Integer sortOrder;
    /** 该配置档当前被哪些能力路由命中（如 ["CHAT","EMBEDDING"]） */
    private List<String> capabilities = new ArrayList<>();
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
