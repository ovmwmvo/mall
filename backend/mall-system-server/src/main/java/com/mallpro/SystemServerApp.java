package com.mallpro;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 【第 10 期 · system-server 独立进程启动类】端口 8090
 *
 * 与主服务（mall-server 8089）的区别：
 *   1. 扫描根包仍是 com.mallpro（共享契约在同一个包空间），
 *      但本模块 classpath 里只有 system 域的命令和 Sys* Mapper，
 *      所以 CmdRegistry 扫到的只有 system:/tenant:/audit: 命令。
 *   2. 不启用 @EnableScheduling——定时任务归主服务，system-server 不做批处理。
 *   3. 第 11 期真分库：独占的 sys_user/role/menu 在 mall_system_learn 库；
 *      sys_tenant/sys_audit_log 是跨域共享表，仍在 mall_pro_learn 业务库。
 *      两个数据源的装配见 config/DataSourceConfig.java，扫描注解已挪到那里。
 */
@SpringBootApplication
@EnableAsync
public class SystemServerApp {
    public static void main(String[] args) {
        SpringApplication.run(SystemServerApp.class, args);
    }
}
