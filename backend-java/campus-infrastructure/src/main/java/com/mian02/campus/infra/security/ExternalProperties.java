package com.mian02.campus.infra.security;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 外部集成配置：QQ 互联 OAuth 与短信服务商（映射 backend/.env 同名环境变量） */
@Data
@Component
@ConfigurationProperties(prefix = "campus.external")
public class ExternalProperties {

    private String env = "development";

    // ---- QQ 互联 ----
    private String qqAppId = "";
    private String qqAppKey = "";
    private String qqRedirectUri = "";
    private String frontendBaseUrl = "http://localhost:5173";

    // ---- 短信 ----
    private String smsProvider = "";
    private int smsCodeTtlSeconds = 300;
    private int smsCodeCooldownSeconds = 60;

    private String aliyunSmsAccessKeyId = "";
    private String aliyunSmsAccessKeySecret = "";
    private String aliyunSmsSignName = "";
    private String aliyunSmsTemplateCode = "";

    private String tencentSmsSecretId = "";
    private String tencentSmsSecretKey = "";
    private String tencentSmsAppId = "";
    private String tencentSmsSignName = "";
    private String tencentSmsTemplateId = "";
    private String tencentSmsRegion = "ap-guangzhou";
}
