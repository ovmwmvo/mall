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
 * 【启动自检 · 强制改密闸门】生产环境忘了开开关就拒绝启动。
 *
 * 背景：force-change 开关默认 false（本地开发照常用种子口令 123456），
 * 但生产如果忘记注入 MALL_FORCE_CHANGE_PASSWORD=true，整个闸门就是摆设——
 * 这比"闸门被刷"严重得多。启动期查一次库：如果 sys_user 里还有 123456 的
 * BCrypt 哈希、而开关又是关的，直接抛异常让进程起不来（fail-fast）。
 *
 * 本地开发两种放行方式（任选其一）：
 *   1. 打开开关：MALL_FORCE_CHANGE_PASSWORD=true（此时闸门生效，不影响验证）
 *   2. 显式豁免：MALL_ALLOW_DEV_WEAK_PASSWORD=true（明确声明"我知道库里有弱口令"）
 * 生产绝不应设置豁免；体检脚本 check-secrets.ps1 会检查这个组合。
 *
 * 为什么放在 ApplicationRunner 而不是 @PostConstruct：
 *   数据源与 Mapper 必须就绪后才能查库；ApplicationRunner 在 context 刷新完成后执行，
 *   此时双数据源已装配好。@Order(1) 让它早于其它 runner。
 */
@Slf4j
@Component
@Order(1)
public class ForceChangePreflight implements ApplicationRunner {
    private static final String DEFAULT = "123456";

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
        // 开关关且无豁免 → 查库里还有多少个 123456 的哈希
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        List<SysUser> users = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getDeleted, 0)
                .isNotNull(SysUser::getPassword));
        long weak = users.stream()
                .filter(u -> encoder.matches(DEFAULT, u.getPassword()))
                .count();
        if (weak > 0) {
            throw new IllegalStateException(String.format(
                    "启动失败：sys_user 中发现 %d 个默认口令(%s)账号，但强制改密开关未打开。" +
                    "请设置 MALL_FORCE_CHANGE_PASSWORD=true；本地开发可显式设置 " +
                    "MALL_ALLOW_DEV_WEAK_PASSWORD=true 豁免（生产禁止）。", weak, DEFAULT));
        }
        log.info("强制改密启动自检：库中无默认口令账号，通过");
    }
}
