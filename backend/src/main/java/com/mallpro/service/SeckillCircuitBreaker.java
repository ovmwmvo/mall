package com.mallpro.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 【第6期 D4 · 轻量熔断器】
 *
 * 为什么需要：补单线程池隔离 + 单笔超时能防"一个请求卡死"，但防不了
 * "数据库整体变慢"——此时每个请求都超时、都重试，线程池很快打满，
 * 下游数据库继续被打，雪崩。熔断的作用是"发现一直失败就先别打了"，
 * 冷却一会儿再放一两个请求去试探。
 *
 * 三态：
 *   CLOSED   正常放行；连续失败达到阈值 → OPEN
 *   OPEN     直接拒绝，不碰数据库；冷却时间到 → HALF_OPEN
 *   HALF_OPEN 只放少量试探请求；全成功 → CLOSED，任一失败 → OPEN
 *
 * 没有引入 Resilience4j：练习项目想看清状态机本身，
 * 一个 synchronized 的类足够讲清原理，也不增加依赖。
 */
@Slf4j
@Component
public class SeckillCircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    /** 连续失败多少次后打开熔断。 */
    @Value("${mall.seckill.compensate.circuit.failure-threshold:3}")
    private int failureThreshold = 3;

    /** 打开后冷却多久（毫秒）才进入半开。 */
    @Value("${mall.seckill.compensate.circuit.cooldown-ms:10000}")
    private long cooldownMs = 10000;

    /** 半开状态最多放几个试探请求。 */
    @Value("${mall.seckill.compensate.circuit.half-open-probes:1}")
    private int halfOpenProbes = 1;

    private State state = State.CLOSED;
    private int consecutiveFailures = 0;
    private long openedAt = 0L;
    private int halfOpenUsed = 0;

    /** 每次补单前调用：这次请求能不能做？ */
    public synchronized boolean allowRequest() {
        if (state == State.OPEN) {
            if (System.currentTimeMillis() - openedAt < cooldownMs) {
                return false;
            }
            state = State.HALF_OPEN;
            halfOpenUsed = 0;
            log.info("熔断冷却结束，进入 HALF_OPEN 试探");
        }
        if (state == State.HALF_OPEN) {
            if (halfOpenUsed >= halfOpenProbes) {
                return false;              // 试探名额用完，等结果
            }
            halfOpenUsed++;
        }
        return true;                       // CLOSED 或拿到试探名额
    }

    /** 补单成功（含幂等命中）：按当前状态收敛。 */
    public synchronized void recordSuccess() {
        if (state == State.HALF_OPEN) {
            // 练习版简化：一次试探成功就关闭熔断
            resetToClosed();
        } else {
            consecutiveFailures = 0;
        }
    }

    /** 补单失败（超时/异常）：累计失败，达到阈值打开熔断。 */
    public synchronized void recordFailure(Throwable error) {
        if (state == State.HALF_OPEN) {
            open("半开试探失败");
            return;
        }
        consecutiveFailures++;
        if (consecutiveFailures >= failureThreshold) {
            open("连续失败 " + consecutiveFailures + " 次");
        }
    }

    private void open(String reason) {
        state = State.OPEN;
        openedAt = System.currentTimeMillis();
        log.warn("秒杀补单熔断打开：{}，冷却 {}ms 后试探", reason, cooldownMs);
    }

    private void resetToClosed() {
        state = State.CLOSED;
        consecutiveFailures = 0;
        halfOpenUsed = 0;
        log.info("秒杀补单熔断关闭，恢复正常");
    }

    /** 测试里隔离用例用：直接复位到 CLOSED，避免上一用例的熔断状态污染下一用例。 */
    public synchronized void reset() {
        resetToClosed();
    }

    /** 给测试和运维命令观察当前状态。 */
    public synchronized State state() {
        // 读的时候也顺便推进 OPEN → HALF_OPEN，避免只有 allowRequest 才推进状态
        if (state == State.OPEN && System.currentTimeMillis() - openedAt >= cooldownMs) {
            state = State.HALF_OPEN;
            halfOpenUsed = 0;
        }
        return state;
    }
}
