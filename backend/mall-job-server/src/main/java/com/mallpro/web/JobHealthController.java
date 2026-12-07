package com.mallpro.web;

import com.mallpro.mq.SeckillOrderConsumer;
import com.mallpro.service.SeckillCompensateService;
import com.mallpro.service.SeckillReconcileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【第 12 期 · 任务进程自检端点】GET /job/health
 *
 * 为什么任务进程必须要有一个 health：
 * 前三个服务的健康标准是"端口在听 + 能返回 200"。任务进程不一样——
 * 它端口听着、进程活着，却可能已经三件事同时罢工：
 *   · Redis 断了 → 消费者静默空转，一条消息都收不到
 *   · MySQL 断了 → 每轮对账抛异常，被 @Scheduled 吞进日志，没人看见
 *   · 线程池被占满 → 补偿一直"超时跳过"
 * 这几种情况都不会让进程退出，所以必须有人主动问它"你最近干成活了吗"。
 *
 * 这里给的三个"活着的证据"：
 *   ① dependencies.redis / mysql —— 现连一次（不是查缓存）
 *   ② consumer.acked / failed / lastMessageAt —— 真的消费过消息吗
 *   ③ reconcile / compensate 的 runCount + lastRunAt —— 定时任务真的在跑吗
 *
 * 判定：依赖不通 → 503 DEGRADED；依赖通但任务还没跑过 → 200 但 status=WARMING，
 * 因为 initialDelay 是 60s/120s，刚启动没跑过是正常的。
 *
 * ⚠️ 生产环境这个端点不该暴露在公网端口上（它泄露了内部拓扑与消费量），
 * 正确做法是绑到 management 端口并加内网 ACL。练习项目为了少一个端口，
 * 先放在业务端口上，名字也直接叫 /job/，一眼能看出是运维口。
 */
@Slf4j
@RestController
@RequestMapping("/job")
public class JobHealthController {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"));

    private final StringRedisTemplate redisTemplate;
    private final DataSource dataSource;
    private final SeckillOrderConsumer consumer;
    private final SeckillReconcileService reconcileService;
    private final SeckillCompensateService compensateService;
    private final String appName;
    private final long startedAt = System.currentTimeMillis();

    public JobHealthController(StringRedisTemplate redisTemplate,
                               DataSource dataSource,
                               SeckillOrderConsumer consumer,
                               SeckillReconcileService reconcileService,
                               SeckillCompensateService compensateService,
                               @Value("${spring.application.name:mall-job-server}") String appName) {
        this.redisTemplate = redisTemplate;
        this.dataSource = dataSource;
        this.consumer = consumer;
        this.reconcileService = reconcileService;
        this.compensateService = compensateService;
        this.appName = appName;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> redisCheck = checkRedis();
        Map<String, Object> mysqlCheck = checkMysql();
        boolean depsOk = Boolean.TRUE.equals(redisCheck.get("ok")) && Boolean.TRUE.equals(mysqlCheck.get("ok"));

        boolean jobsRan = reconcileService.getRunCount() > 0 || compensateService.getRunCount() > 0;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app", appName);
        body.put("status", !depsOk ? "DEGRADED" : (jobsRan ? "UP" : "WARMING"));
        body.put("uptimeSeconds", (System.currentTimeMillis() - startedAt) / 1000);
        body.put("now", TIME_FMT.format(Instant.now()));

        Map<String, Object> deps = new LinkedHashMap<>();
        deps.put("redis", redisCheck);
        deps.put("mysql", mysqlCheck);
        body.put("dependencies", deps);

        Map<String, Object> consumerInfo = new LinkedHashMap<>();
        consumerInfo.put("name", consumer.getConsumerName());
        consumerInfo.put("acked", consumer.getAckedCount());
        consumerInfo.put("leftInPending", consumer.getFailedCount());
        consumerInfo.put("lastMessageAt", formatTs(consumer.getLastMessageAt()));
        body.put("consumer", consumerInfo);

        Map<String, Object> reconcile = new LinkedHashMap<>();
        reconcile.put("rounds", reconcileService.getRunCount());
        reconcile.put("lastRunAt", formatTs(reconcileService.getLastRunAt()));
        reconcile.put("lastIssueCount", reconcileService.getLastIssueCount());
        body.put("reconcile", reconcile);

        Map<String, Object> compensate = new LinkedHashMap<>();
        compensate.put("rounds", compensateService.getRunCount());
        compensate.put("lastRunAt", formatTs(compensateService.getLastRunAt()));
        compensate.put("lastFixedCount", compensateService.getLastFixedCount());
        compensate.put("circuit", compensateService.getCircuitBreaker().state().name());
        body.put("compensate", compensate);

        return depsOk
                ? ResponseEntity.ok(body)
                : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    private Map<String, Object> checkRedis() {
        Map<String, Object> result = new LinkedHashMap<>();
        long begin = System.currentTimeMillis();
        try {
            String pong = redisTemplate.execute(connection -> connection.ping(), true);
            result.put("ok", "PONG".equalsIgnoreCase(pong));
            result.put("latencyMs", System.currentTimeMillis() - begin);
        } catch (Exception e) {
            log.warn("健康检查：Redis 不可用：{}", e.getMessage());
            result.put("ok", false);
            result.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        return result;
    }

    private Map<String, Object> checkMysql() {
        Map<String, Object> result = new LinkedHashMap<>();
        long begin = System.currentTimeMillis();
        try (Connection connection = dataSource.getConnection()) {
            boolean valid = connection.isValid(2);
            result.put("ok", valid);
            result.put("latencyMs", System.currentTimeMillis() - begin);
        } catch (Exception e) {
            log.warn("健康检查：MySQL 不可用：{}", e.getMessage());
            result.put("ok", false);
            result.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        return result;
    }

    private String formatTs(long epochMillis) {
        return epochMillis <= 0 ? null : TIME_FMT.format(Instant.ofEpochMilli(epochMillis));
    }
}
