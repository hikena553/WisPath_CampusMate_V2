package com.mian02.campus.module.setting.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SettingOut {

    private Integer id;
    private String key;
    private String value;
    private String description;
}
