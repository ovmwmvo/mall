package com.mallpro.cmd.address;

import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C 端 · 地址列表】默认地址排最前，其余按创建时间倒序。
 * 只查自己的（listByUser 带 userId 过滤），别人的地址一条都看不到。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ADDRESS_LIST)
public class AddressListCmd extends BaseAddressCmd {

    public AddressListCmd(MemberAddressMapper mapper) {
        super(mapper);
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        return mapper.listByUser(UserContext.getUserId());
    }
}
