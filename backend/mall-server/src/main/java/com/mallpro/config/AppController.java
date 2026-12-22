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
 * 【第 2 步 · 统一入口】★ 整个后端的中枢
 * 任务：全后端只有 /app/{serviceCode} 这一个 URL，GET/POST 都进这里分发。
 *
 *   4. 【事件链：先跳过】原项目这里有 publisher.publishEvent(...) 写审计日志，
 *      那是第 2 步的进阶内容（下面 event/ 目录的骨架）。先让登录闭环跑通，
 *      回来再加这行——所以本文件暂不注入 ApplicationEventPublisher。
 *
 * 这个类是"命令模式"的调度中心：前端传 serviceCode 字符串 → 查表 → 校验权限 → 执行。
 * 新功能不用加 Controller，只要写一个带 @MiniCmd 的 Cmd 类，注册表自动发现。
 */

@RestController
@Slf4j
public class AppController {
    private final CmdRegistry registry;
    private final ApplicationEventPublisher publisher;
    private final DefaultPasswordGuard passwordGuard;
    private final RefreshCookieService refreshCookie;

    /** 【默认口令强制修改】仍带 mustChangePassword 标记的 token 只放行这些命令（业主侧）。 */
    private static final java.util.Set<String> ALLOW_WHEN_MUST_CHANGE = java.util.Set.of(
            "member.changePassword", "member.logout", "auth.whoami", "member.refresh");
    // 第 11 期：SystemGateway 已下线。Gateway（48080）按 serviceCode 前缀
    // 直接用 lb:// 路由到 system-server，主服务不再承担二跳转发职责。

    /**
     * C 端业主可访问的 serviceCode 白名单。
     * 后台命令大多没声明 permission（登录即可用），所以必须在入口按 userType 白名单隔离，
     * 否则业主 token 也能调 tenant:create / system:user:save。
     */
    private static final java.util.Set<String> MEMBER_ALLOWED = java.util.Set.of(
            "member.login", "member.register", "member.logout", "member.refresh", "member.captcha",
            "member.changePassword",
            "auth.whoami",
            "goods:list", "goods:detail",
            "cart:add", "cart:list", "cart:update", "cart:remove",
            "order:create", "order:list", "order:detail", "order:pay", "order:cancel", "order:finish",
            "order:updateAddress",
            "address:add", "address:list", "address:detail", "address:update",
            "address:delete", "address:setDefault",
            "seckill:activity", "seckill:do");
    public AppController(CmdRegistry registry, ApplicationEventPublisher publisher,
                         DefaultPasswordGuard passwordGuard, RefreshCookieService refreshCookie) {
        this.registry = registry;
        this.publisher = publisher;
        this.passwordGuard = passwordGuard;
        this.refreshCookie = refreshCookie;
    }

    @GetMapping("/app/{serviceCode}")
    public R<?>get(@PathVariable String serviceCode,
                   @RequestParam Map<String,String>params,
                   HttpServletRequest request, HttpServletResponse response){
        return dispatch(serviceCode,params,request,response);
    }
    @PostMapping("/app/{serviceCode}")
    public R<?>post(@PathVariable String serviceCode,
                     @RequestParam Map<String,String>params,
                     HttpServletRequest request, HttpServletResponse response){
        return dispatch(serviceCode,params,request,response);
    }
    private  R<?> dispatch(String serviceCode,
                         Map<String,String>params,HttpServletRequest request,
                         HttpServletResponse response){
        long start = System.currentTimeMillis();
        // 【IP 维度限流】唯一入口解析客户端 IP 放进 ThreadLocal（取 XFF 最后一段=网关追加的真实对端），
        // 登录命令只读不写；finally 清理，防止线程池复用串请求
        com.mallpro.common.ClientIpContext.set(com.mallpro.common.ClientIpContext.extract(
                request.getHeader("X-Forwarded-For"), request.getHeader("X-Real-IP"), request.getRemoteAddr()));
        try {
            // 第 11 期：system 域命令不再在这里二跳转发——Gateway（48080）按
            // serviceCode 前缀直接 lb:// 到 system-server。本进程只处理业务域命令；
            // 若有人绕过 Gateway 直连 8089 请求 system:*，这里会 404（本进程没这个 Cmd），
            // 而不是悄悄转发——让"绕路"显式失败，比隐式代理更安全。
            Cmd cmd = registry.find(serviceCode);
            if (cmd == null)throw new BizException(404,"不认识这个命令："+serviceCode);

            // 【2026-12-09 代码审计 P0】默认拒绝：permission 管"登录后能不能做"，
            // allowAnonymous 管"要不要登录"。以前 permission 为空就啥也不查，
            // 导致 seckill:compensate 这类命令匿名可调（写库补单）。
            // 注意：内部调用由 ContextPropagationFilter 还原过 UserContext，isLogin() 为 true，不会误挡。
            MiniCmd meta = registry.meta(serviceCode);
            if (meta == null || !meta.allowAnonymous()) {
                if (!UserContext.isLogin()) throw new BizException(401,"请先登录");
            }

            // 三端隔离：C 端 member token 只能调白名单命令。
            // 后台命令大多没声明 permission（靠登录即可），不能只靠权限注解挡 member。
            if (UserContext.get() != null
                    && "member".equals(UserContext.get().getUserType())
                    && !MEMBER_ALLOWED.contains(serviceCode)) {
                throw new BizException(403, "业主账号无权访问：" + serviceCode);
            }

            // 【默认口令强制修改 · 2026-12-22】与 system 进程同款前置闸门；
            // 放行 member.refresh 是因为续期会重查库重判，签出来的仍是受限令牌。
            if (passwordGuard.isEnabled() && UserContext.get() != null
                    && UserContext.get().isMustChangePassword()
                    && !ALLOW_WHEN_MUST_CHANGE.contains(serviceCode)) {
                throw new BizException(403, "请先修改默认口令");
            }

            boolean memberCall = UserContext.get() != null
                    && "member".equals(UserContext.get().getUserType());
            // 复用上面已取到的 meta：这里只做"登录之后还能不能做"的权限校验。
            if(meta != null && !meta.permission().isEmpty() && !memberCall){
                // C 端业主没有后台权限标识，授权完全靠上面的 MEMBER_ALLOWED 白名单；
                // 白名单里的命令跳过 permission 校验，否则 goods:list 这类命令会误挡业主
                if (!UserContext.isLogin())throw new BizException(401,"请先登录");
                java.util.List<String> roles = UserContext.get().getRoles();
                if(!UserContext.hasPermission(meta.permission())
                        && (roles == null || !roles.contains("super_admin"))){
                    throw new BizException(403,"没有权限："+meta.permission());
                }
            }

            Long tenantId = UserContext.get() == null ? null : UserContext.get().getTenantId();
            Long userId = UserContext.get() == null ? null : UserContext.get().getUserId();
            String userName = UserContext.get() == null ? null : UserContext.get().getUsername();
            // 审计脱敏：规则在 api 模块的 AuditMaskUtil，两个进程共用同一份（防漂移）
            publisher.publishEvent(new RequestEvent(this,serviceCode,
                    com.mallpro.common.AuditMaskUtil.mask(params),start
                    ,tenantId,userId,userName));

            // 【refresh httpOnly Cookie】参数优先，缺省时从 Cookie 补入（双轨兼容）
            String refreshFromCookie = refreshCookie.resolve(request, params);
            if (refreshFromCookie != null) params.put("refreshToken", refreshFromCookie);

            cmd.validate(params);
            Object data = cmd.doCmd(params);
            if (data instanceof Map<?, ?> map && map.get("refreshToken") instanceof String rt) {
                refreshCookie.write(response, rt);
            }
            return R.ok(data);
        }catch (BizException e){
            return R.fail(e.getCode(),e.getMessage());
        }catch (Exception e){
            // 【2026-12-09 P1】这道 catch 比 GlobalExceptionHandler 更靠前，
            // 异常到不了那个 Handler——所以脱敏必须在这里做，别只改 Handler。
            String traceId = java.util.UUID.randomUUID().toString().substring(0, 8);
            log.error("命令执行异常 {} traceId={}：{}", serviceCode, traceId, e.getMessage(), e);
            return R.fail(500, "系统异常，请联系管理员（traceId: " + traceId + "）");
        } finally {
            if ("member.logout".equals(serviceCode)) refreshCookie.clear(response);
            com.mallpro.common.ClientIpContext.clear();
        }
    }

    // 脱敏逻辑已提到 api 模块的 AuditMaskUtil（第 10 期双进程共享），
    // 本类不再自己维护一份——两个进程必须写出同样脱敏的审计日志。
}
