package com.mian02.campus.module.ai.dto;

import lombok.Data;

/** 一键启用：把某能力路由到该配置档（capability 为空则只启用配置档本身） */
@Data
public class ActivateRequest {

    private String capability;
}
