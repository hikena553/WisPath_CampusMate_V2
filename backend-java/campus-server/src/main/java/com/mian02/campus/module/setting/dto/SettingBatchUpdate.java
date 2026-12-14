package com.mian02.campus.module.setting.dto;

import lombok.Data;

import java.util.Map;

@Data
public class SettingBatchUpdate {

    private Map<String, Object> settings;
}
