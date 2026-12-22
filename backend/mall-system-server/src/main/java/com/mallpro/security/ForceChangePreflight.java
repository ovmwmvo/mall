package com.mallpro.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 【启动自检 · 强制改密闸门】生产忘了开开关就拒绝启动。
 *
 * 双路判定（2026-12-22 优化，取代原来的全表 BCrypt 扫描）：
 *   A 主路：SELECT COUNT(*) WHERE weak_password=1 —— 毫秒级，标记由登录/改密/重置三处维护。
 *   B 兜底：只查已知种子账号（admin/shopadmin），逐个 BCrypt 比对 —— 防标记漏维护/老库没迁移。
 * 两路任一命中即拒启动。B 路只有几个账号，成本可忽略。
 *
 * 为什么还要 B 路：weak_password 是"写入时记"的派生数据，若某条写路径漏维护、
 * 或老库没跑 weak-password-flag.sql，单靠 A 路会假阴性。种子账号是默认口令的
 * 主要来源，兜底查它们成本极低、收益明确。
 *
 * 放行两条路：MALL_FORCE_CHANGE_PASSWORD=true（闸门生效）或
 * MALL_ALLOW_DEV_WEAK_PASSWORD=true（本地显式豁免，生产禁止）。
 */
@Slf4j
@Component
@Order(1)
public class ForceChangePreflight implements ApplicationRunner {
    private static final String DEFAULT = "123456";
    private static final List<String> SEED_ACCOUNTS = List.of("admin", "shopadmin");

    private final SysUserMapper userMapper;
    private final boolean forceChangeEnabled;
    private final boolean allowDevWeakPassword;

    public ForceChangePreflight(SysUserMapper userMapper,
                                DefaultPasswordGuard guard,
                                @Value("${MALL_ALLOW_DEV_WEAK_PASSWORD:false}") boolean allowDevWeakPassword) {
        this.userMapper = userMapper;
        this.forceChangeEnabled = guard.isEnabled();
        this.allowDevWeakPassword = allowDevWeakPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (forceChangeEnabled || allowDevWeakPassword) {
            log.info("强制改密启动自检：开关={} 开发豁免={}，跳过弱口令扫描", forceChangeEnabled, allowDevWeakPassword);
            return;
        }
        long weak = countByFlag() + countBySeedAccounts();
        if (weak > 0) {
            throw new IllegalStateException(String.format(
                    "启动失败：sys_user 中发现 %d 个默认口令(%s)账号，但强制改密开关未打开。" +
                    "请设置 MALL_FORCE_CHANGE_PASSWORD=true；本地开发可显式设置 " +
                    "MALL_ALLOW_DEV_WEAK_PASSWORD=true 豁免（生产禁止）。", weak, DEFAULT));
        }
        log.info("强制改密启动自检：标记列 + 种子账号双路均未发现默认口令，通过");
    }

    /** A 主路：走标记列，count(*) 毫秒级。老库没这列时返回 0，由 B 路兜底。 */
    private long countByFlag() {
        try {
            return userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                    .eq(SysUser::getDeleted, 0)
                    .eq(SysUser::getWeakPassword, 1));
        } catch (Exception e) {
            log.warn("启动自检：weak_password 列不可用（未执行迁移？），仅用种子账号兜底：{}", e.getMessage());
            return 0;
        }
    }

    /** B 兜底：只查已知种子账号，逐个 BCrypt 比对（只在开关关闭时执行，账号数固定）。 */
    private long countBySeedAccounts() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        List<SysUser> seeds = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .in(SysUser::getUsername, SEED_ACCOUNTS)
                .eq(SysUser::getDeleted, 0));
        return seeds.stream()
                .filter(u -> u.getPassword() != null && encoder.matches(DEFAULT, u.getPassword()))
                .count();
    }
}
