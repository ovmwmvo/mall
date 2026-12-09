package com.mallpro.config;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusProperties;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;

/**
 * 【第 11 期 · 真分库】双数据源装配
 *
 * 背景：system-server 现在跨两个物理库（都是 mall_system 账号）：
 *   ┌─ mall_system_learn（新库，独占表）：sys_user / sys_role / sys_menu / sys_role_menu / sys_user_role
 *   └─ mall_pro_learn（业务库，共享表）：sys_tenant / sys_audit_log
 *
 * 为什么共享表不一起搬：主服务的 TenantAccessGuard（每请求查租户启停）、
 * MemberRegisterCmd（注册校验小区）、AuditListener（业务域审计）都要读它们。
 * 全搬走会让主服务跨库，那才是真正的分布式事务泥潭。留原地，主服务单数据源不动。
 *
 * 实现要点（照抄时注意三处坑）：
 *   1. 两个 DataSource 用 @ConfigurationProperties 绑不同前缀；主库加 @Primary，
 *      否则测试里的 @Autowired JdbcTemplate 会报多个 bean 歧义。
 *   2. 每个 SqlSessionFactory 要显式 setPlugins(mybatisPlusInterceptor)——
 *      MyBatis-Plus 的分页插件是全局 Bean，但不会自动挂到手写的第二个工厂上，
 *      漏了会导致 system 库侧 selectPage() 的 total 不准。
 *   3. @MapperScan 分别指定 sqlSessionFactoryRef，且 basePackages 按分包隔离：
 *      mapper.system → system 工厂；mapper.shared → shared 工厂。
 */
@Configuration
public class DataSourceConfig {

    /** 独占表库：system 域主库，设为 @Primary 让 JdbcTemplate 默认走这里 */
    @Bean(name = "systemDataSource")
    @Primary
    @ConfigurationProperties(prefix = "spring.datasource.system")
    public DataSourceProperties systemDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean(name = "systemDs")
    @Primary
    public DataSource systemDataSource(@Qualifier("systemDataSource") DataSourceProperties props) {
        // 用 initializeDataSourceBuilder()：它会把 yml 的 url → Hikari 的 jdbcUrl，
        // 直接 DataSourceBuilder.create().build() 在 Boot 3 会报 "jdbcUrl is required"
        return props.initializeDataSourceBuilder().build();
    }

    /** 共享表库：业务库，只放 sys_tenant / sys_audit_log */
    @Bean(name = "sharedDataSourceProps")
    @ConfigurationProperties(prefix = "spring.datasource.shared")
    public DataSourceProperties sharedDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean(name = "sharedDataSource")
    public DataSource sharedDataSource(@Qualifier("sharedDataSourceProps") DataSourceProperties props) {
        return props.initializeDataSourceBuilder().build();
    }

    /**
     * 共享表库的 JdbcTemplate：测试清理 sys_tenant / sys_audit_log 时用
     * @Qualifier("sharedJdbcTemplate") 注入。
     *
     * 必须绑定 sharedDataSource（业务库 mall_pro_learn），不能绑 @Primary 的 systemDs——
     * 否则测试 tearDown 会去 mall_system_learn 里删 sys_audit_log，报 "table doesn't exist"。
     */
    @Bean(name = "sharedJdbcTemplate")
    public org.springframework.jdbc.core.JdbcTemplate sharedJdbcTemplate(
            @Qualifier("sharedDataSource") DataSource sharedDataSource) {
        return new org.springframework.jdbc.core.JdbcTemplate(sharedDataSource);
    }

    /** 独占表工厂：挂 system 库 + 分页插件 */
    @Bean(name = "systemSqlSessionFactory")
    @Primary
    public SqlSessionFactory systemSqlSessionFactory(
            @Qualifier("systemDs") DataSource ds,
            MybatisPlusInterceptor interceptor,
            MybatisPlusProperties props) throws Exception {
        return buildFactory(ds, interceptor, props);
    }

    /** 共享表工厂：挂业务库 + 分页插件（审计列表也用 selectPage） */
    @Bean(name = "sharedSqlSessionFactory")
    public SqlSessionFactory sharedSqlSessionFactory(
            @Qualifier("sharedDataSource") DataSource ds,
            MybatisPlusInterceptor interceptor,
            MybatisPlusProperties props) throws Exception {
        return buildFactory(ds, interceptor, props);
    }

    private SqlSessionFactory buildFactory(DataSource ds, MybatisPlusInterceptor interceptor,
                                           MybatisPlusProperties props) throws Exception {
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setPlugins(interceptor);
        // 逻辑删除（deleted=1）、id 自增等全局规则来自 yml 的 mybatis-plus.global-config，
        // 不传的话手写的工厂会用默认值——逻辑删除会退化成物理删除，非常危险。
        factory.setGlobalConfig(props.getGlobalConfig());
        MybatisConfiguration config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        factory.setConfiguration(config);
        // 不设 mapperLocations：system-server 全部用 BaseMapper + 注解 SQL，没有 XML。
        // 硬设 classpath:mapper/*.xml 在目录不存在时会直接抛 FileNotFoundException。
        return factory.getObject();
    }
}
