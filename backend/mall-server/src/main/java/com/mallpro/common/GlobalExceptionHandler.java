package com.mallpro.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 【第 1 步 · 全局异常兜底】
 * 任务：把控制器抛出的异常统一转成 R.fail，避免把堆栈直接吐给前端。
 *   1. 加 @RestControllerAdvice 注解 = 全局的 @Controller + @ResponseBody 增强。
 *   2. 写两个 @ExceptionHandler 方法：
 *        handleBiz(BizException e)  -> R.fail(e.getCode(), e.getMessage())
 *        handleOther(Exception e)   -> 打日志 + R.fail(500, "系统异常")
 *   3. 方法返回值都是 R<?>，这样异常也走统一返回结构。
 * 为什么需要它：没有它时，Cmd 里 throw new BizException(403, ...) 会变成
 * Spring 默认的 500 HTML 错误页；有了它，前端拿到的是 {code:403, msg:...} JSON，
 * request.js 的拦截器才能正确处理。
 */

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(BizException.class)
    public R<?> handleBiz(BizException e){
        return R.fail(e.getCode(), e.getMessage());
    }
    @ExceptionHandler(Exception.class)
    public R<?> handleException(Exception e){
        // 【2026-12-09 P1】异常脱敏：堆栈/表名/SQL 只进服务端日志，不回前端。
        // 的风险是 e.getMessage() 可能带出 SQL、包路径、表名，给攻击者省掉探测成本。
        // 生成一个短 traceId 同时写日志和响应：用户报障时报这个 id，运维能精确捞到日志。
        String traceId = java.util.UUID.randomUUID().toString().substring(0, 8);
        log.error("系统异常 traceId={}", traceId, e);
        return R.fail(500, "系统异常，请联系管理员（traceId: " + traceId + "）");
    }
}
