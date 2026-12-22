package com.mallpro.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 【启动自检 · 强制改密闸门（业主侧）】与 system-server 同构，查 member_user。
 *
 * 开关关且无开发豁免时，若库里还有 123456 的 BCrypt 哈希 → 启动失败。
 * 放行两条路：MALL_FORCE_CHANGE_PASSWORD=true（闸门生效）或
 * MALL_ALLOW_DEV_WEAK_PASSWORD=true（本地显式豁免，生产禁止）。
 */
@Slf4j
@Component
@Order(1)
public class ForceChangePreflight implements ApplicationRunner {
    private static final String DEFAULT = "123456";

    private final MemberUserMapper userMapper;
    private final boolean forceChangeEnabled;
    private final boolean allowDevWeakPassword;

    public ForceChangePreflight(MemberUserMapper userMapper,
                                DefaultPasswordGuard guard,
                                @Value("${MALL_ALLOW_DEV_WEAK_PASSWORD:false}") boolean allowDevWeakPassword) {
        this.userMapper = userMapper;
        this.forceChangeEnabled = guard.isEnabled();
        this.allowDevWeakPassword = allowDevWeakPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (forceChangeEnabled || allowDevWeakPassword) {
            log.info("强制改密启动自检（业主侧）：开关={} 开发豁免={}，跳过弱口令扫描",
                    forceChangeEnabled, allowDevWeakPassword);
            return;
        }
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        List<MemberUser> users = userMapper.selectList(new LambdaQueryWrapper<MemberUser>()
                .eq(MemberUser::getDeleted, 0)
                .isNotNull(MemberUser::getPassword));
        long weak = users.stream()
                .filter(u -> encoder.matches(DEFAULT, u.getPassword()))
                .count();
        if (weak > 0) {
            throw new IllegalStateException(String.format(
                    "启动失败：member_user 中发现 %d 个默认口令(%s)账号，但强制改密开关未打开。" +
                    "请设置 MALL_FORCE_CHANGE_PASSWORD=true；本地开发可显式设置 " +
                    "MALL_ALLOW_DEV_WEAK_PASSWORD=true 豁免（生产禁止）。", weak, DEFAULT));
        }
        log.info("强制改密启动自检（业主侧）：库中无默认口令账号，通过");
    }
}
