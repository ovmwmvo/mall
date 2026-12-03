package com.mallpro.cmd.address;

import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberAddress;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 【C 端 · 新增收货地址】
 *
 * 规则：
 *   1. 只有 C 端业主能加（requireMember，后台 admin 挡掉）。
 *   2. 每人最多 20 条（防刷）。
 *   3. isDefault=1 时"先清后设"：把旧默认清掉再插入，保证默认地址唯一。
 *      加 @Transactional：清默认和插入要么都成功要么都回滚。
 *   4. 第一条地址自动设为默认（体验细节：不用手动再点一次）。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ADDRESS_ADD)
public class AddressAddCmd extends BaseAddressCmd {

    public AddressAddCmd(MemberAddressMapper mapper) {
        super(mapper);
    }

    @Override
    public void validate(Map<String, String> params) {
        super.validate(params);
        validateAddressFields(params);
    }

    @Override
    @Transactional
    public Object doCmd(Map<String, String> params) {
        long userId = UserContext.getUserId();
        long tenantId = TenantContext.get() == null ? 0L : TenantContext.get();

        // 数量上限
        if (mapper.listByUser(userId).size() >= MAX_ADDRESS_COUNT) {
            throw new BizException("收货地址最多 " + MAX_ADDRESS_COUNT + " 条");
        }

        MemberAddress address = new MemberAddress();
        address.setTenantId(tenantId);
        address.setUserId(userId);
        fill(address, params);

        boolean wantDefault = "1".equals(params.get("isDefault"));
        // 第一条地址自动设默认；否则按用户勾选
        boolean makeDefault = wantDefault || mapper.listByUser(userId).isEmpty();
        if (makeDefault) {
            mapper.clearDefault(userId, 0L);   // 排除 id=0（新地址还没 id），等于清掉全部旧默认
        }
        address.setIsDefault(makeDefault ? 1 : 0);

        mapper.insert(address);
        return address;
    }

    /** 把校验过的参数填进实体（新增/编辑共用，字段含义见 BaseAddressCmd）。 */
    void fill(MemberAddress address, Map<String, String> params) {
        address.setReceiver(trim(params.get("receiver")));
        address.setPhone(trim(params.get("phone")));
        address.setProvince(trim(params.get("province")));
        address.setCity(trim(params.get("city")));
        address.setDistrict(trim(params.get("district")));
        address.setDetail(trim(params.get("detail")));
    }
}
