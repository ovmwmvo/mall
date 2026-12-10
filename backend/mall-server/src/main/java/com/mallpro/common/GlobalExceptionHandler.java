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
    /**
     * 【2026-12-10】访问不存在的静态资源路径（如 GET /）时，Spring 6.1 抛这个异常。
     * 以前落到下面的通用 handleException → HTTP 200 + body code:500，
     * 把"路由不存在"误报成"系统内部出错"，探活时极具误导性。
     * 这里单独收口成正经的 HTTP 404 + body code:404。
     *
     * 注意：这个异常在 Spring 的 ResourceHttpRequestHandler 里抛，不经过 AppController，
     * 所以只改 AppController 的 catch 没用——必须在 @RestControllerAdvice 层处理。
     */
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NOT_FOUND)
    public R<?> handleNoResource(org.springframework.web.servlet.resource.NoResourceFoundException e){
        return R.fail(404, "资源不存在");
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
