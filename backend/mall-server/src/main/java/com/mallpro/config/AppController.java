package com.mallpro.config;

import com.mallpro.cmd.Cmd;
import com.mallpro.cmd.CmdRegistry;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.R;
import com.mallpro.event.RequestEvent;
import com.mallpro.security.UserContext;
import jakarta.servlet.http.HttpServletRequest;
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
 *
 * 任务：全后端只有 /app/{serviceCode} 这一个 URL，GET/POST 都进这里分发。
 *
 * 提示：
 *   1. @Slf4j + @RestController，构造器注入 CmdRegistry。
 *   2. 两个入口方法（几乎一样，都调 dispatch）：
 *        @GetMapping("/app/{serviceCode}")  -> get(...)
 *        @PostMapping("/app/{serviceCode}") -> post(...)
 *      参数：@PathVariable String serviceCode, @RequestParam Map<String,String> params
 *   3. dispatch(serviceCode, params, request) 核心逻辑：
 *        Cmd cmd = registry.find(serviceCode);
 *        null → throw new BizException(404, "不认识这个命令：" + serviceCode)
 *        MiniCmd meta = registry.meta(serviceCode);
 *        若 meta != null 且 permission 非空：
 *          !UserContext.isLogin() → throw new BizException(401, "请先登录")
 *          !UserContext.hasPermission(permission) 且 roles 不含 super_admin → throw 403
 *        cmd.validate(params);
 *        Object data = cmd.doCmd(params);
 *        return R.ok(data);
 *        catch (BizException e) → R.fail(e.getCode(), e.getMessage())
 *        catch (Exception e) → log.error + R.fail(500, ...)
 *
 *   4. 【事件链：先跳过】原项目这里有 publisher.publishEvent(...) 写审计日志，
 *      那是第 2 步的进阶内容（下面 event/ 目录的骨架）。先让登录闭环跑通，
 *      回来再加这行——所以本文件暂不注入 ApplicationEventPublisher。
 *
 * 这个类是"命令模式"的调度中心：前端传 serviceCode 字符串 → 查表 → 校验权限 → 执行。
 * 新功能不用加 Controller，只要写一个带 @MiniCmd 的 Cmd 类，注册表自动发现。
 */
// TODO: 定义 AppController
@RestController
@Slf4j
public class AppController {
    private final CmdRegistry registry;
    private final ApplicationEventPublisher publisher;
    private final SystemGateway systemGateway;   // 第 10 期：system 域命令转发到 8090

    /**
     * C 端业主可访问的 serviceCode 白名单。
     * 后台命令大多没声明 permission（登录即可用），所以必须在入口按 userType 白名单隔离，
     * 否则业主 token 也能调 tenant:create / system:user:save。
     */
    private static final java.util.Set<String> MEMBER_ALLOWED = java.util.Set.of(
            "member.login", "member.register",
            "auth.whoami",
            "goods:list", "goods:detail",
            "cart:add", "cart:list", "cart:update", "cart:remove",
            "order:create", "order:list", "order:detail", "order:pay", "order:cancel", "order:finish",
            "order:updateAddress",
            "address:add", "address:list", "address:detail", "address:update",
            "address:delete", "address:setDefault",
            "seckill:activity", "seckill:do");
    public AppController(CmdRegistry registry, ApplicationEventPublisher publisher,
                         SystemGateway systemGateway) {
        this.registry = registry;
        this.publisher = publisher;
        this.systemGateway = systemGateway;
    }

    @GetMapping("/app/{serviceCode}")
    public R<?>get(@PathVariable String serviceCode,
                   @RequestParam Map<String,String>params,
                   HttpServletRequest request){
        return dispatch(serviceCode,params,request);
    }
    @PostMapping("/app/{serviceCode}")
    public R<?>post(@PathVariable String serviceCode,
                     @RequestParam Map<String,String>params,
                     HttpServletRequest request){
        return dispatch(serviceCode,params,request);
    }
    private  R<?> dispatch(String serviceCode,
                         Map<String,String>params,HttpServletRequest request){
        long start = System.currentTimeMillis();
        try {
            // 【第 10 期 · 进程边界】system 域命令不在本进程执行，转发到 system-server。
            // 先记一条 source=proxy 的审计，system-server 执行时会再记一条 source=local，
            // 两条构成完整调用链（不是重复日志）。
            if (SystemGateway.shouldForward(serviceCode)) {
                publisher.publishEvent(new RequestEvent(this, serviceCode,
                        com.mallpro.common.AuditMaskUtil.mask(params), start,
                        UserContext.get() == null ? null : UserContext.get().getTenantId(),
                        UserContext.get() == null ? null : UserContext.get().getUserId(),
                        UserContext.get() == null ? null : UserContext.get().getUsername())
                        .asProxy());
                return systemGateway.forward(serviceCode, params);
            }

            Cmd cmd = registry.find(serviceCode);
            if (cmd == null)throw new BizException(404,"不认识这个命令："+serviceCode);

            // 三端隔离：C 端 member token 只能调白名单命令。
            // 后台命令大多没声明 permission（靠登录即可），不能只靠权限注解挡 member。
            if (UserContext.get() != null
                    && "member".equals(UserContext.get().getUserType())
                    && !MEMBER_ALLOWED.contains(serviceCode)) {
                throw new BizException(403, "业主账号无权访问：" + serviceCode);
            }

            boolean memberCall = UserContext.get() != null
                    && "member".equals(UserContext.get().getUserType());
            MiniCmd meta = registry.meta(serviceCode);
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

            cmd.validate(params);
            Object data = cmd.doCmd(params);
            return R.ok(data);
        }catch (BizException e){
            return R.fail(e.getCode(),e.getMessage());
        }catch (Exception e){
            log.error("命令执行异常{}：{}",serviceCode,e.getMessage(),e);
            return R.fail(500,"系统异常："+e.getMessage());
        }
    }

    // 脱敏逻辑已提到 api 模块的 AuditMaskUtil（第 10 期双进程共享），
    // 本类不再自己维护一份——两个进程必须写出同样脱敏的审计日志。
}
