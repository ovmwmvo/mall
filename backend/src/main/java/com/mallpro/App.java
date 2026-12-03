package com.mallpro;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 【第 1 步 · 启动类】
 *
 * 任务：让这个 Spring Boot 应用能启动起来。
 *
 * 提示：
 *   1. 加 @SpringBootApplication 注解——它是"配置类 + 自动配置 + 组件扫描"三合一。
 *      组件扫描默认扫本包（com.mallpro）及其所有子包，所以你把 Cmd/Controller
 *      放在 com.mallpro.xxx 下都会被自动发现。
 *   2. main 方法里调用 SpringApplication.run(本类.class, args)。
 *
 * 写完后：用 mvn.cmd -f backend/pom.xml -q -DskipTests package 打包，
 *         再 java -jar target/mall-pro-learn-backend-0.0.1.jar --server.port=8089
 *         看到 Tomcat started on port 8089 就成功。
 */
// TODO: 在这里写你的代码
@SpringBootApplication
@EnableAsync
@EnableScheduling
public class App {

    // TODO: 写 main 方法
    public static void main(String[] args) {
        SpringApplication.run(App.class,args);
    }
}
