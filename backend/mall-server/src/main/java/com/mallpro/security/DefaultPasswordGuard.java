package com.mallpro.security;

import com.mallpro.common.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 【默认口令强制修改 · M3 闭环】（2026-12-22 从本体 mall-pro 移植到 learn）
 *
 * 背景：种子库业务用户的口令是 BCrypt(123456)`（见「上线前 #2 改默认口令」——连接口令
 * 已全部强随机化，业务测试口令有意保留）。仅靠"提醒用户改"不够：绕过页面直接 curl
 * 仍能用默认口令的 token 调业务命令。这里把"必须改密"写进 JWT claim，统一入口拦截。
 *
 * 判定口径与本体一致：
 *   - 登录时用户刚输入明文 → {@link #isDefaultPassword(String)}
 *   - 续期时从库里查到的是 BCrypt 密文 → {@link #isDefaultHash(String)}
 *   - 改密时新口令不能还是默认口令 → {@link #validateNewPassword(String)}
 *
 * 开关 {@code mall.password.force-change.enabled} 默认 false：开发环境照常用种子口令，
 * 生产 profile 打开。关闭时所有判定一律返回 false、校验不生效，现有行为完全不变。
 */
@Component
public class DefaultPasswordGuard {

    /** 种子库业务用户的默认口令（不是任何连接口令）。 */
    public static final String DEFAULT_PASSWORD = "123456";

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final boolean enabled;

    public DefaultPasswordGuard(@Value("${mall.password.force-change.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() { return enabled; }

    /** 明文是否仍是默认口令（登录时用户刚输的就是明文）。 */
    public boolean isDefaultPassword(String rawPassword) {
        return enabled && DEFAULT_PASSWORD.equals(rawPassword);
    }

    /** BCrypt 密文是否仍是默认口令（续期时从库里查到的）。 */
    public boolean isDefaultHash(String encodedPassword) {
        return enabled && encodedPassword != null
                && encoder.matches(DEFAULT_PASSWORD, encodedPassword);
    }

    /** 新口令不能还是默认口令，否则改了等于没改；顺手把长度口径也统一到一处。 */
    public void validateNewPassword(String raw) {
        if (!enabled) return;
        if (raw == null || raw.length() < 6 || raw.length() > 50) {
            throw new BizException(400, "新密码长度需 6~50");
        }
        if (DEFAULT_PASSWORD.equals(raw)) {
            throw new BizException(400, "新密码不能使用默认口令");
        }
    }
}
