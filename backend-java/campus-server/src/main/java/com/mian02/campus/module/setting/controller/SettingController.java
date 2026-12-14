package com.mian02.campus.module.setting.controller;

import com.mian02.campus.module.setting.dto.SettingBatchUpdate;
import com.mian02.campus.module.setting.dto.SettingOut;
import com.mian02.campus.module.setting.dto.SettingUpdate;
import com.mian02.campus.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 系统设置（/api/settings）。注意 /public 必须与 /{key} 区分：Spring 字面量路径优先匹配 */
@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
public class SettingController {

    private final SettingService settingService;

    @GetMapping
    public List<SettingOut> listAll() {
        return settingService.listAll();
    }

    @PutMapping
    public Map<String, Object> batchUpdate(@RequestBody SettingBatchUpdate req) {
        return settingService.batchUpdate(req.getSettings());
    }

    @GetMapping("/public")
    public Map<String, String> publicSettings() {
        return settingService.publicSettings();
    }

    @GetMapping("/voice/info")
    public Map<String, Object> voiceInfo() {
        return settingService.voicePipelineInfo();
    }

    @GetMapping("/{key}")
    public SettingOut getOne(@PathVariable("key") String key) {
        return settingService.getOne(key);
    }

    @PutMapping("/{key}")
    public SettingOut updateOne(@PathVariable("key") String key, @RequestBody SettingUpdate req) {
        return settingService.updateOne(key, req);
    }
}
