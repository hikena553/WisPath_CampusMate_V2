package com.mian02.campus.module.setting.controller;

import com.mian02.campus.module.setting.service.WechatMpService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 微信小程序部署接口（对应 Python app/api/wechat_mp.py）：
 * 配置完备度 / 未保存先校验 AppID+AppSecret / 四步部署链路（读取配置→校验→生成工程→上传代码）。
 * 路由鉴权由 route-rules.json 限定为管理员。
 */
@RestController
@RequestMapping("/api/settings/wechat-mp")
@RequiredArgsConstructor
public class WechatMpController {

    private final WechatMpService wechatMpService;

    public record VerifyRequest(String appid, String appsecret) {
    }

    public record DeployRequest(String version, String desc, Boolean upload) {
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        return wechatMpService.configStatus();
    }

    @PostMapping("/verify")
    public Map<String, Object> verify(@RequestBody(required = false) VerifyRequest req) {
        VerifyRequest data = req == null ? new VerifyRequest(null, null) : req;
        Map<String, String> cfg = wechatMpService.loadConfig();
        String appid = data.appid() != null && !data.appid().isEmpty() && !data.appid().contains("****")
                ? data.appid() : cfg.get("appid");
        String appsecret = data.appsecret() != null && !data.appsecret().isEmpty() && !data.appsecret().contains("****")
                ? data.appsecret() : cfg.get("appsecret");
        return wechatMpService.verifyCredentials(appid == null ? "" : appid,
                appsecret == null ? "" : appsecret);
    }

    @PostMapping("/deploy")
    public Map<String, Object> deploy(@RequestBody(required = false) DeployRequest req) {
        DeployRequest data = req == null ? new DeployRequest(null, null, true) : req;
        boolean upload = data.upload() == null || data.upload();
        return wechatMpService.deploy(data.version(), data.desc(), upload);
    }
}
