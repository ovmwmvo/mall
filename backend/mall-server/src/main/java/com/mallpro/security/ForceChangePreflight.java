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

import java.util.Collections;
import java.util.List;

/**
 * 【启动自检 · 强制改密闸门（业主侧）】与 system-server 同构，查 member_user。
 * A 主路 count(*) where weak_password=1；B 兜底只查种子账号（本项目业主种子账号名不固定，
 * 用 status=1 且创建时间最早的少量账号近似——实际业主默认口令由 A 路标记覆盖）。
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
        long weak = countByFlag() + countBySeedAccounts();
        if (weak > 0) {
            throw new IllegalStateException(String.format(
                    "启动失败：member_user 中发现 %d 个默认口令(%s)账号，但强制改密开关未打开。" +
                    "请设置 MALL_FORCE_CHANGE_PASSWORD=true；本地开发可显式设置 " +
                    "MALL_ALLOW_DEV_WEAK_PASSWORD=true 豁免（生产禁止）。", weak, DEFAULT));
        }
        log.info("强制改密启动自检（业主侧）：标记列 + 种子账号双路均未发现默认口令，通过");
    }

    /** A 主路：走标记列，count(*) 毫秒级。 */
    private long countByFlag() {
        try {
            return userMapper.selectCount(new LambdaQueryWrapper<MemberUser>()
                    .eq(MemberUser::getDeleted, 0)
                    .eq(MemberUser::getWeakPassword, 1));
        } catch (Exception e) {
            log.warn("启动自检（业主侧）：weak_password 列不可用，仅用种子账号兜底：{}", e.getMessage());
            return 0;
        }
    }

    /**
     * B 兜底：业主种子账号名不固定（手机号），改为只查 id 最小的少量账号（LIMIT 5）。
     * 用 last("LIMIT 5") 而非查全部，避免扫全表；真正的全量判定靠 A 路标记。
     */
    private long countBySeedAccounts() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        List<MemberUser> seeds = userMapper.selectList(new LambdaQueryWrapper<MemberUser>()
                .eq(MemberUser::getDeleted, 0)
                .orderByAsc(MemberUser::getId)
                .last("LIMIT 5"));
        return seeds.stream()
                .filter(u -> u.getPassword() != null && encoder.matches(DEFAULT, u.getPassword()))
                .count();
    }
}
