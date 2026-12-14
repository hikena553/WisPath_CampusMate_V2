package com.mian02.campus;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 智慧校园 AI 服务平台 · Java 后端启动类。
 * 模块划分见 com.mian02.campus.module.*（每个模块 controller/service/mapper/entity/dto）。
 * 排除 UserDetailsServiceAutoConfiguration：认证完全走 JWT，不需要 Spring 生成的默认密码。
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
@MapperScan(basePackages = "com.mian02.campus.module", annotationClass = Mapper.class)
public class CampusApplication {

    public static void main(String[] args) {
        SpringApplication.run(CampusApplication.class, args);
    }
}
