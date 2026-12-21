package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.service.CaptchaService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【图形验证码 · auth.captcha】（后台登录用，匿名可调）
 *
 * 登录页先调它拿一张图：{ captchaId, image(data:image/svg+xml;base64), expireIn }；
 * 登录时把 captchaId + 用户输入的 captchaCode 一并提交给 auth.login。
 * 每次调用生成一张新图并存 Redis（captcha:{captchaId}，TTL 120s，一次性 GETDEL）。
 * 匿名原因：登录前没有身份；返回的只是图片和随机 id，不含敏感数据。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.AUTH_CAPTCHA, allowAnonymous = true)
public class CaptchaCmd extends BaseCmd {

    private final CaptchaService captchaService;

    public CaptchaCmd(CaptchaService captchaService) {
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
