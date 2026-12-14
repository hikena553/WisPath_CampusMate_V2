package com.mian02.campus.module.ai.dto;

import lombok.Data;

@Data
public class AgentCreateRequest {

    private String code;
    private String name;
    private String description;
    private String systemPrompt;
    private String toolsJson;
    private String knowledgeCategories;
    private String triggerKeywords;
    private String model;
    private Double temperature = 0.5;
    private Integer maxTokens = 2600;
    private Boolean enabled = true;
    private Integer sortOrder;
}
