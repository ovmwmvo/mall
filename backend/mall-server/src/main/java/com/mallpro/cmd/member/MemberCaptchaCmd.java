package com.mallpro.cmd.member;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.service.CaptchaService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C 端图形验证码 · member.captcha】（业主登录用，匿名可调）
 *
 * 与后台 auth.captcha 同构：返回 { captchaId, image, expireIn }；
 * 登录时 captchaId + captchaCode 随 member.login 一起提交。
 * 归主服务（8089）管，因为业主登录/注册都在本进程。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.MEMBER_CAPTCHA, allowAnonymous = true)
public class MemberCaptchaCmd extends BaseCmd {

    private final CaptchaService captchaService;

    public MemberCaptchaCmd(CaptchaService captchaService) {
        this.captchaService = captchaService;
    }

    @Override
    public void validate(Map<String, String> params) {
        // 无入参
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        return captchaService.generate();
    }
}
