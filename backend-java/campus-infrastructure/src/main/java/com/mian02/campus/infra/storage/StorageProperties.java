package com.mian02.campus.infra.storage;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 本地文件存储配置：默认与 Python 共用 backend/uploads，过渡期两边看到同一批文件 */
@Data
@Component
@ConfigurationProperties(prefix = "campus.storage")
public class StorageProperties {

    private String uploadDir = "../backend/uploads";
}
