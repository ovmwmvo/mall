package com.mallpro.cmd.member;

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
 * 【C 端图形验证码 · member.captcha】（业主登录用，匿名可调）
 *
 * 与后台 auth.captcha 同构：返回 { captchaId, image, expireIn }；
 * 登录时 captchaId + captchaCode 随 member.login 一起提交。
 * 归主服务（8089）管，因为业主登录/注册都在本进程。
 *
 * IP 频控同 auth.captcha：login:captchaRate:{ip}，默认每分钟 60 次，超限 429。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.MEMBER_CAPTCHA, allowAnonymous = true)
public class MemberCaptchaCmd extends BaseCmd {

    private final CaptchaService captchaService;
    private final LoginGuardService loginGuard;

    public MemberCaptchaCmd(CaptchaService captchaService, LoginGuardService loginGuard) {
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
