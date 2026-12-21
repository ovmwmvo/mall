package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ClientIpContext;
import com.mallpro.common.ServiceCodes;
import com.mallpro.service.CaptchaService;
import com.mallpro.service.LoginGuardService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【图形验证码 · auth.captcha】（后台登录用，匿名可调）
 *
 * 登录页先调它拿一张图：{ captchaId, image(data:image/svg+xml;base64), expireIn }；
 * 登录时把 captchaId + 用户输入的 captchaCode 一并提交给 auth.login。
 * 每次调用生成一张新图并存 Redis（captcha:{captchaId}，TTL 120s，一次性 GETDEL）。
 * 匿名原因：登录前没有身份；返回的只是图片和随机 id，不含敏感数据。
 *
 * 【IP 频控】每次发图都写一个 Redis 键，匿名可调就必须限频：
 * 同 IP 每分钟超过 mall.login.captcha-limit-per-minute（默认 60）→ 429，防刷内存 / 批量换图穷举。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.AUTH_CAPTCHA, allowAnonymous = true)
public class CaptchaCmd extends BaseCmd {

    private final CaptchaService captchaService;
    private final LoginGuardService loginGuard;

    public CaptchaCmd(CaptchaService captchaService, LoginGuardService loginGuard) {
        this.captchaService = captchaService;
        this.loginGuard = loginGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        // 无入参
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        if (!loginGuard.tryAcquireCaptcha(ClientIpContext.get())) {
            throw new BizException(429, "操作过于频繁，请 1 分钟后再试");
        }
        return captchaService.generate();
    }
}
