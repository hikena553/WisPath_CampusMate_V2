package com.mian02.campus.module.setting.controller;

import com.mian02.campus.module.setting.service.BrandingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/** 品牌设计接口（/api/settings/branding/generate、/upload） */
@RestController
@RequestMapping("/api/settings/branding")
@RequiredArgsConstructor
public class BrandingController {

    private final BrandingService brandingService;

    public record GenerateRequest(String prompt, Integer count, String size) {
    }

    @PostMapping("/generate")
    public Map<String, Object> generate(@RequestBody GenerateRequest req) {
        return brandingService.generate(req.prompt(), req.count(), req.size());
    }

    @PostMapping("/upload")
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file) throws Exception {
        return brandingService.upload(file);
    }
}
