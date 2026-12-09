package com.mallpro.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 【C1 · 分页插件】
 *-@Configuration：标记这是一个配置类，用来集中定义 Bean
 *-@Bean：写在配置类里面，方法上，把方法返回的对象交给 Spring 容器管理，变成 Spring Bean
 * 任务：注册 MyBatis-Plus 分页拦截器，让 selectPage() 真正生效。
 * 没有这个 Bean，selectPage() 虽然不报错，但 total 不准（甚至不分页）——
 * 这是 MyBatis-Plus 新手最常踩的坑之一。
 */

@Configuration
public class MybatisPlusConfig {
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}
