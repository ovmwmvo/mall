package com.mallpro.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * 共享表 Mapper（sys_tenant/sys_audit_log，在业务库 mall_pro_learn）
 * 绑定 shared 库的 SqlSessionFactory。
 */
@Configuration
@MapperScan(basePackages = "com.mallpro.mapper.shared",
        sqlSessionFactoryRef = "sharedSqlSessionFactory")
public class SharedMapperScanConfig {
}
