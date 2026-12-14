package com.mian02.campus.module.setting.service;

import com.mian02.campus.module.setting.dto.SettingOut;
import com.mian02.campus.module.setting.dto.SettingUpdate;

import java.util.List;
import java.util.Map;

public interface SettingService {

    List<SettingOut> listAll();

    SettingOut getOne(String key);

    SettingOut updateOne(String key, SettingUpdate req);

    Map<String, Object> batchUpdate(Map<String, Object> settings);

    Map<String, String> publicSettings();

    Map<String, Object> voicePipelineInfo();
}
