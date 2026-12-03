package com.mallpro.cmd.address;

import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.mapper.MemberAddressMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C 端 · 地址详情】按 id 查，但归属不是自己的直接报"地址不存在"（findOwned）。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ADDRESS_DETAIL)
public class AddressDetailCmd extends BaseAddressCmd {

    public AddressDetailCmd(MemberAddressMapper mapper) {
        super(mapper);
    }

    @Override
    public void validate(Map<String, String> params) {
        super.validate(params);
        requireLong(params, "id");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long id = Long.parseLong(params.get("id"));
        return findOwned(id);
    }
}
