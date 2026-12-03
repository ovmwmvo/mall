package com.mallpro.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 【C1 · 分页插件】
 *
 * 任务：注册 MyBatis-Plus 分页拦截器，让 selectPage() 真正生效。
 *
 * 提示：
 *   @Configuration
 *   @Bean
 *   public MybatisPlusInterceptor mybatisPlusInterceptor() {
 *       MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
 *       interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
 *       return interceptor;
 *   }
 *
 * 没有这个 Bean，selectPage() 虽然不报错，但 total 不准（甚至不分页）——
 * 这是 MyBatis-Plus 新手最常踩的坑之一。
 *
 * import 已经写好了，你只需写注解 + 方法。
 */
// TODO: 定义 MybatisPlusConfig
@Configuration
public class MybatisPlusConfig {
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}
