package com.mian02.campus.module.ai.dto;

import lombok.Data;

@Data
public class AgentUpdateRequest {

    private String name;
    private String description;
    private String systemPrompt;
    private String toolsJson;
    private String knowledgeCategories;
    private String triggerKeywords;
    private String model;
    private Double temperature;
    private Integer maxTokens;
    private Boolean enabled;
    private Integer sortOrder;
}
