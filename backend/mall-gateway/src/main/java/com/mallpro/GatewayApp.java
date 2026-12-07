package com.mallpro;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 【第 11 期 · 统一入口启动类】端口 48080
 *
 * 与另外两个服务的区别：这是 WebFlux（响应式），不是 servlet MVC。
 * 所以：
 *   1. 没有 @EnableScheduling / @EnableAsync——网关不做业务，不跑定时任务
 *   2. 没有任何 Cmd / Mapper——只按路由规则转发，不认识 serviceCode 的业务含义
 *   3. 不解析 JWT——Authorization 头原样透传给下游，由下游各自验签
 *
 * 路由规则写在 application.yml，匹配的是 /app/{serviceCode} 这一段路径。
 */
@SpringBootApplication
public class GatewayApp {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApp.class, args);
    }
}
