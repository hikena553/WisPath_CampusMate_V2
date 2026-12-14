package com.mian02.campus.infra.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 应用层默认值补齐（对齐 Python SQLAlchemy `default=datetime.now(timezone.utc)`）：
 * 多数表的 created_at / updated_at 是 NOT NULL 且无数据库默认值，由 Python 侧赋值。
 * Java 插入时若字段为 null，统一补当前 UTC 时间（与 Python naive UTC 约定一致）。
 * 注意：用户/实体显式赋值时不覆盖。
 */
@Configuration
public class MyBatisAutoFillConfig {

    @Bean
    public MetaObjectHandler campusMetaObjectHandler() {
        return new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject metaObject) {
                LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                setIfNull(metaObject, "createdAt", now);
                setIfNull(metaObject, "updatedAt", now);
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                setIfNull(metaObject, "updatedAt", LocalDateTime.now(ZoneOffset.UTC));
            }

            private void setIfNull(MetaObject metaObject, String field, LocalDateTime value) {
                if (metaObject.hasSetter(field) && getFieldValByName(field, metaObject) == null) {
                    setFieldValByName(field, value, metaObject);
                }
            }
        };
    }
}
