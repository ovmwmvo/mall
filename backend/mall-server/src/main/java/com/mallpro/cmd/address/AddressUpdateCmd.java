package com.mallpro.cmd.address;

import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberAddress;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 【C 端 · 编辑地址】
 *
 * 归属校验：findOwned —— 别人的地址 id 一律报"地址不存在"。
 * 编辑也可以顺带改默认：勾了 isDefault=1 就"先清后设"，
 * 和 AddressAddCmd 同一套规则，包在同一个事务里。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ADDRESS_UPDATE)
public class AddressUpdateCmd extends BaseAddressCmd {

    private final AddressAddCmd addCmd;   // 复用 fill()，字段一一对应不重复写

    public AddressUpdateCmd(MemberAddressMapper mapper, AddressAddCmd addCmd) {
        super(mapper);
        this.addCmd = addCmd;
    }

    @Override
    public void validate(Map<String, String> params) {
        super.validate(params);
        requireLong(params, "id");
        validateAddressFields(params);
    }

    @Override
    @Transactional
    public Object doCmd(Map<String, String> params) {
        long id = Long.parseLong(params.get("id"));
        MemberAddress address = findOwned(id);

        addCmd.fill(address, params);

        if ("1".equals(params.get("isDefault"))) {
            mapper.clearDefault(UserContext.getUserId(), id);
            address.setIsDefault(1);
        } else if (address.getIsDefault() != null && address.getIsDefault() == 1) {
            // 编辑的是当前默认地址且用户取消了勾选 → 允许 0 条默认，不自动顶替
            address.setIsDefault(0);
        }

        mapper.updateById(address);
        return mapper.selectById(id);
    }
}
