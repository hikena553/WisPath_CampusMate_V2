package com.mian02.campus.module.ai.dto;

import lombok.Data;

import java.util.Map;

/** 按能力路由覆盖：{ "CHAT": profileId | null, "EMBEDDING": profileId | null, ... } */
@Data
public class RoutesUpdateRequest {

    private Map<String, Long> routes;
}
