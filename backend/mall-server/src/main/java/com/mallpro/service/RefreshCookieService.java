package com.mallpro.service;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;

/**
 * 【refresh token 改 httpOnly Cookie · 2026-12-22】
 *
 * 背景：双 token 体系里 refresh 一直存 localStorage，XSS 能直接偷走一张 7 天有效的刷新令牌。
 * 改用 httpOnly Cookie 后，JS 读不到它，XSS 即便拿到 access 也没法长期续期。
 *
 * 实现放在统一入口 AppController 层（Cmd 保持纯命令、不依赖 Servlet）：
 *   - 登录 / 续期成功 → 这里 Set-Cookie；
 *   - auth.refresh / member.refresh 参数里没带 refreshToken → 这里从 Cookie 补进 params；
 *   - 登出 → 无论成功失败都清 Cookie。
 *
 * 双轨兼容：请求里显式带 refreshToken 参数仍然优先（老客户端 / curl / 现有单测不受影响），
 * 响应体里也仍返回 refreshToken（JS 可读但不落 localStorage），真正的安全边界是"不再落盘 + httpOnly"。
 *
 * SameSite=Strict 防跨站携带；生产 HTTPS 时把 secure 打开（mall.refresh.cookie.secure=true）。
 */
@Service
public class RefreshCookieService {

    public static final String COOKIE_NAME = "mall_refresh";

    @Value("${mall.refresh.cookie.secure:false}")
    private boolean secure;

    @Value("${mall.refresh.cookie.same-site:Strict}")
    private String sameSite;

    @Value("${mall.jwt.refresh-expiration-ms:604800000}")
    private long refreshExpirationMs;

    /** 参数优先；没有则从 Cookie 取。返回 null 表示两边都没有。 */
    public String resolve(HttpServletRequest request, Map<String, String> params) {
        String fromParam = params == null ? null : params.get("refreshToken");
        if (fromParam != null && !fromParam.isBlank()) return fromParam;
        Cookie[] cookies = request == null ? null : request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (COOKIE_NAME.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                    return c.getValue();
                }
            }
        }
        return null;
    }

    /** 登录 / 续期成功后下发（HttpOnly，JS 读不到）。 */
    public void write(HttpServletResponse response, String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) return;
        response.addHeader(HttpHeaders.SET_COOKIE, base(refreshToken)
                .maxAge(Duration.ofMillis(refreshExpirationMs))
                .build().toString());
    }

    /** 登出清除：Max-Age=0，SameSite/Path/Secure 必须与写入时一致，否则浏览器不认。 */
    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, base("")
                .maxAge(Duration.ZERO)
                .build().toString());
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite(sameSite)
                .path("/app");
    }
}
