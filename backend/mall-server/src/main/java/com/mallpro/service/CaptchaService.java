package com.mallpro.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 【图形验证码】登录防爆破的第二道闸（在账号锁定之外）。
 *
 * 机制（一个 Redis 键）：
 *   captcha:{captchaId} = "ABCD"（4 位大写字符）   TTL = mall.captcha.ttl-seconds（默认 120s）
 *   校验用 GETDEL：无论对错，校验一次就作废（错误后前端必须刷新验证码再试），
 *   防止「拿一张图反复试」的在线爆破；比对忽略大小写。
 *
 * 为什么返回 SVG（base64 data URI）而不是引入 Kaptcha / Hutool 等依赖：
 *   教学项目零新增依赖；SVG 由浏览器渲染，服务端不需要字体/图形环境（无 AWT headless 坑）。
 *   字符加了随机旋转 + 干扰线 + 噪点，挡脚本级别的 OCR 够用；真实生产可换行为验证码/滑块。
 *
 * 什么时候要求验证码（自适应，见 LoginCmd / MemberLoginCmd）：
 *   - 账号维度失败次数 >= mall.captcha.required-after-failures（默认 2）→ 必须带；
 *   - 前端每次都带（captchaId 出现就校验），所以正常用户从第一次起就在做验证。
 *   这样脚本/老客户端首次登录不受影响（阈值前不强制），但一旦开始猜密码就必须过验证码。
 *
 * 两个进程各放一份（与 JwtUtil / LoginGuardService 同构）：Redis 共用、逻辑同源。
 */
@Service
public class CaptchaService {

    public static final String KEY_PREFIX = "captcha:";

    /** 去掉易混淆字符：0/O、1/I/L */
    private static final String CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final String[] COLORS = {
            "#1f5fa8", "#8a3ffc", "#1a7f5a", "#b54708", "#b42318", "#0e7090"
    };

    private final StringRedisTemplate redis;
    private final SecureRandom random = new SecureRandom();

    @Value("${mall.captcha.ttl-seconds:120}")
    private long ttlSeconds = 120;

    public CaptchaService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 生成一张验证码：写 Redis，返回 { captchaId, image(data:image/svg+xml;base64,...), expireIn }。
     * 明文只存服务端，接口只回图片——前端拿不到答案，只能靠识别。
     */
    public Map<String, Object> generate() {
        String code = randomCode(4);
        String captchaId = UUID.randomUUID().toString().replace("-", "");
        redis.opsForValue().set(KEY_PREFIX + captchaId, code, Duration.ofSeconds(ttlSeconds));
        Map<String, Object> result = new HashMap<>();
        result.put("captchaId", captchaId);
        result.put("image", "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString(renderSvg(code).getBytes(StandardCharsets.UTF_8)));
        result.put("expireIn", ttlSeconds);
        return result;
    }

    /**
     * 校验验证码（一次性：GETDEL，对错都作废）。id/答案为空、已过期、已用过、答案不符 → false。
     */
    public boolean verify(String captchaId, String captchaCode) {
        if (captchaId == null || captchaId.isBlank() || captchaCode == null || captchaCode.isBlank()) {
            return false;
        }
        String expected = redis.opsForValue().getAndDelete(KEY_PREFIX + captchaId.trim());
        return expected != null && expected.equalsIgnoreCase(captchaCode.trim());
    }

    public long getTtlSeconds() {
        return ttlSeconds;
    }

    private String randomCode(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
        }
        return sb.toString();
    }

    /** 120x40 的 SVG：浅底 + 干扰线 + 噪点 + 逐字符随机旋转（每个字符独立 transform，抗切割略好一点）。 */
    private String renderSvg(String code) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"120\" height=\"40\" viewBox=\"0 0 120 40\">");
        sb.append("<rect width=\"120\" height=\"40\" rx=\"6\" fill=\"#f2f5fa\"/>");
        for (int i = 0; i < 5; i++) {
            sb.append("<line x1=\"").append(random.nextInt(120))
              .append("\" y1=\"").append(random.nextInt(40))
              .append("\" x2=\"").append(random.nextInt(120))
              .append("\" y2=\"").append(random.nextInt(40))
              .append("\" stroke=\"").append(color()).append("\" stroke-width=\"1\" opacity=\"0.55\"/>");
        }
        for (int i = 0; i < 18; i++) {
            sb.append("<circle cx=\"").append(random.nextInt(120))
              .append("\" cy=\"").append(random.nextInt(40))
              .append("\" r=\"1\" fill=\"").append(color()).append("\" opacity=\"0.5\"/>");
        }
        for (int i = 0; i < code.length(); i++) {
            int x = 15 + i * 25;
            int y = 27 + random.nextInt(5) - 2;
            int angle = random.nextInt(41) - 20;
            sb.append("<text x=\"").append(x).append("\" y=\"").append(y)
              .append("\" font-size=\"24\" font-weight=\"bold\"")
              .append(" font-family=\"'Comic Sans MS','Segoe UI',Arial,sans-serif\"")
              .append(" fill=\"").append(color()).append("\"")
              .append(" transform=\"rotate(").append(angle).append(' ').append(x).append(' ').append(y).append(")\">")
              .append(code.charAt(i)).append("</text>");
        }
        sb.append("</svg>");
        return sb.toString();
    }

    private String color() {
        return COLORS[random.nextInt(COLORS.length)];
    }
}
