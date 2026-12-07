package com.mallpro;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 【第 12 期 · job-server 启动类】端口 8091
 *
 * 与另外两个进程的区别，一眼就能从注解看出来：
 *
 *   mall-server（8089）      @EnableScheduling + @EnableAsync + 全套 Cmd/Security
 *   mall-system-server（8090）@EnableAsync，<b>没有</b> @EnableScheduling
 *   mall-job-server（8091）  @EnableScheduling + @EnableAsync，<b>没有</b> Cmd/Security
 *
 * @EnableScheduling 是这三期里最关键的一行：它决定"谁的 @Scheduled 会真的跑"。
 * 第 10 期 system-server 特意不写它，就是怕两个进程重复跑批；
 * 第 12 期反过来，把它从业务进程挪到这个进程——**同一时刻只应有一个地方开启**。
 *
 * 扫描根包仍是 com.mallpro（与另两个进程同一个包空间），
 * 但本模块 classpath 里只打包了秒杀相关的 entity/mapper/mq/service，
 * 所以扫出来的 Bean 只有消费者、对账、补偿这三块。
 *
 * 为什么 @MapperScan 写在这里而不是单独的 Config 类：
 * 本进程只有一个数据源、一组 Mapper，放在启动类上最直观，
 * 读者不用再跳一个文件去确认"到底扫了哪个包"。
 */
@SpringBootApplication
@EnableScheduling
@EnableAsync
@MapperScan("com.mallpro.mapper")
public class JobServerApp {

    public static void main(String[] args) {
        SpringApplication.run(JobServerApp.class, args);
    }
}
