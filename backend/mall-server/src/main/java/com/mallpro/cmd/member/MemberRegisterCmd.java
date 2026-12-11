package com.mallpro.cmd.member;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
import com.mallpro.mapper.SysTenantMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C 端 · 业主注册】
 *
 * 注册必须带 tenantId（小区），且租户必须存在且状态正常。
 * 幂等：uk_tenant_member_username 唯一键；重复注册返回业务错误。
 */
@Component
// 注册时还没有身份，显式开匿名（2026-12-09 代码审计 P0）
@MiniCmd(serviceCode = ServiceCodes.MEMBER_REGISTER, allowAnonymous = true)
public class MemberRegisterCmd extends BaseCmd {

    private final MemberUserMapper mapper;
    private final SysTenantMapper tenantMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public MemberRegisterCmd(MemberUserMapper mapper, SysTenantMapper tenantMapper) {
        this.mapper = mapper;
        this.tenantMapper = tenantMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        // 【P2 参数校验】正则/长度/必填收进 MemberRegisterReq 注解，
        // 规则声明在 DTO 上，不再藏在命令实现里。@NotBlank 顺带挡住"传了但全空白"。
        checkBean(params, com.mallpro.validation.req.MemberRegisterReq.class);
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long tenantId = Long.parseLong(params.get("tenantId"));
        var tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || tenant.getStatus() == null || tenant.getStatus() != 1) {
            throw new BizException("小区/商家不存在或已停用");
        }
        String username = params.get("username");
        if (mapper.findByUsername(tenantId, username) != null) {
            throw new BizException("该账号已注册");
        }
        // 【三端体系 · 配额硬拦】平台 tenant 0 是超管，不受配额限制。
        // 老租户迁移后 maxMembers=9999，不会被误锁；新租户默认 500。
        if (tenantId != 0L) {
            Integer quota = tenant.getMaxMembers();
            if (quota != null && quota > 0) {
                long used = mapper.selectCount(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<MemberUser>()
                        .eq(MemberUser::getTenantId, tenantId).eq(MemberUser::getDeleted, 0));
                if (used >= quota) {
                    throw new BizException("业主配额已满（上限 " + quota + "），请联系平台管理员");
                }
            }
        }

        MemberUser user = new MemberUser();
        user.setTenantId(tenantId);
        user.setUsername(username);
        user.setPassword(encoder.encode(params.get("password")));  // BCrypt，绝不存明文
        user.setNickname(params.getOrDefault("nickname", username));
        user.setPhone(params.get("phone"));
        user.setStatus(1);
        mapper.insert(user);
        // 绝不返回整个 entity——password 是 BCrypt 密文也不能外泄
        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("id", user.getId());
        result.put("tenantId", user.getTenantId());
        result.put("username", user.getUsername());
        result.put("nickname", user.getNickname());
        result.put("userType", MemberLoginCmd.USER_TYPE);
        return result;
    }
}
