package com.mallpro.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * 独占表 Mapper（sys_user/role/menu）绑定 system 库的 SqlSessionFactory。
 *
 * 必须是顶层 @Configuration 类，不能塞进 DataSourceConfig 的静态内部类——
 * 那样 MapperScannerConfigurer 的注册时机可能晚于 Mapper  bean 的创建，
 * sqlSessionFactoryRef 静默失效，Mapper 全绑到 @Primary 那个工厂上。
 */
@Configuration
@MapperScan(basePackages = "com.mallpro.mapper.system",
        sqlSessionFactoryRef = "systemSqlSessionFactory")
public class SystemMapperScanConfig {
}
