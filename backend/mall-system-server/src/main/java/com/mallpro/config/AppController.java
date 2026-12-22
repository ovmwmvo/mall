package com.mallpro.config;

import com.mallpro.cmd.Cmd;
import com.mallpro.cmd.CmdRegistry;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.R;
import com.mallpro.event.RequestEvent;
import com.mallpro.security.DefaultPasswordGuard;
import com.mallpro.security.UserContext;
import com.mallpro.service.RefreshCookieService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 【第 10 期 · system-server 精简入口】
 * 与主服务 AppController 的区别：
 *   1. 没有网关转发逻辑——本进程就是终点，只处理本地注册的命令
 *   2. 没有 member 白名单——外部 member token 到不了这里（主服务已挡），
 *      到达的请求都带合法内部令牌，ContextPropagationFilter 已还原上下文
 *   3. 审计事件 source 默认 local（RequestEvent 的默认值），与主服务 proxy 记录区分
 *
 * 安全前提：ContextPropagationFilter 校验内部令牌；若有人绕过主服务直连 8090，
 * 没有合法令牌 + 带 X-Mall-* 头 → 403。直接带 JWT 调用会被 JwtAuthFilter 解析，
 * 但 8090 不应对外暴露（部署时用防火墙/网络策略限制）。
 */
@RestController
@Slf4j
public class AppController {

    private final CmdRegistry registry;
    private final ApplicationEventPublisher publisher;
    private final DefaultPasswordGuard passwordGuard;
    private final RefreshCookieService refreshCookie;

    /** 【默认口令强制修改】仍带 mustChangePassword 标记的 token 只放行这些命令。 */
    private static final java.util.Set<String> ALLOW_WHEN_MUST_CHANGE = java.util.Set.of(
            "auth.changePassword", "auth.logout", "auth.whoami", "auth.refresh");

    public AppController(CmdRegistry registry, ApplicationEventPublisher publisher,
                         DefaultPasswordGuard passwordGuard, RefreshCookieService refreshCookie) {
        this.registry = registry;
        this.publisher = publisher;
        this.passwordGuard = passwordGuard;
        this.refreshCookie = refreshCookie;
    }

    @GetMapping("/app/{serviceCode}")
    public R<?> get(@PathVariable String serviceCode,
                    @RequestParam Map<String, String> params,
                    HttpServletRequest request, HttpServletResponse response) {
        return dispatch(serviceCode, params, request, response);
    }

    @PostMapping("/app/{serviceCode}")
    public R<?> post(@PathVariable String serviceCode,
                     @RequestParam Map<String, String> params,
                     HttpServletRequest request, HttpServletResponse response) {
        return dispatch(serviceCode, params, request, response);
    }

    private R<?> dispatch(String serviceCode, Map<String, String> params,
                          HttpServletRequest request, HttpServletResponse response) {
        long start = System.currentTimeMillis();
        // 【IP 维度限流】唯一入口在这里解析客户端 IP 放进 ThreadLocal，登录命令只读不写
        com.mallpro.common.ClientIpContext.set(com.mallpro.common.ClientIpContext.extract(
                request.getHeader("X-Forwarded-For"), request.getHeader("X-Real-IP"), request.getRemoteAddr()));
        try {
            Cmd cmd = registry.find(serviceCode);
            if (cmd == null) throw new BizException(404, "不认识这个命令：" + serviceCode);

            MiniCmd meta = registry.meta(serviceCode);
            // 【2026-12-09 代码审计 P0】默认拒绝：permission 为空 ≠ 可以匿名。
            // 只有显式 allowAnonymous=true 的命令（auth.login）才跳过登录闸门。
            if (meta == null || !meta.allowAnonymous()) {
                if (!UserContext.isLogin()) throw new BizException(401, "请先登录");
            }
            // 【默认口令强制修改 · 2026-12-22】闸门在统一入口、权限校验之前：
            // 未改密时统一提示，绕过前端直接 curl 也调不通业务命令。标记来自 JWT claim；
            // 放行 auth.refresh 是因为续期会重查库重判，签出来的仍是带标记的受限令牌。
            if (passwordGuard.isEnabled() && UserContext.get() != null
                    && UserContext.get().isMustChangePassword()
                    && !ALLOW_WHEN_MUST_CHANGE.contains(serviceCode)) {
                throw new BizException(403, "请先修改默认口令");
            }

            if (meta != null && !meta.permission().isEmpty()) {
                if (!UserContext.isLogin()) throw new BizException(401, "请先登录");
                var roles = UserContext.get().getRoles();
                if (!UserContext.hasPermission(meta.permission())
                        && (roles == null || !roles.contains("super_admin"))) {
                    throw new BizException(403, "没有权限：" + meta.permission());
                }
            }

            Long tenantId = UserContext.get() == null ? null : UserContext.get().getTenantId();
            Long userId = UserContext.get() == null ? null : UserContext.get().getUserId();
            String username = UserContext.get() == null ? null : UserContext.get().getUsername();
            publisher.publishEvent(new RequestEvent(this, serviceCode,
                    com.mallpro.common.AuditMaskUtil.mask(params), start,
                    tenantId, userId, username));   // 默认 source=local

            // 【refresh httpOnly Cookie】参数优先，缺省时从 Cookie 补入（双轨兼容）
            String refreshFromCookie = refreshCookie.resolve(request, params);
            if (refreshFromCookie != null) params.put("refreshToken", refreshFromCookie);

            cmd.validate(params);
            Object data = cmd.doCmd(params);
            if (data instanceof Map<?, ?> map && map.get("refreshToken") instanceof String rt) {
                refreshCookie.write(response, rt);
            }
            return R.ok(data);
        } catch (BizException e) {
            return R.fail(e.getCode(), e.getMessage());
        } catch (Exception e) {
            // 【2026-12-09 P1】同主服务：异常在此收口，不会进 GlobalExceptionHandler，
            // 脱敏必须在这层做（traceId 写日志 + 固定文案回前端）。
            String traceId = java.util.UUID.randomUUID().toString().substring(0, 8);
            log.error("system-server 命令执行异常 {} traceId={}：{}", serviceCode, traceId, e.getMessage(), e);
            return R.fail(500, "系统异常，请联系管理员（traceId: " + traceId + "）");
        } finally {
            if ("auth.logout".equals(serviceCode)) refreshCookie.clear(response);
            com.mallpro.common.ClientIpContext.clear();   // 线程池复用：必须清，否则下一个请求读到上个 IP
        }
    }
}
