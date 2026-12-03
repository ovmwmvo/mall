package com.mallpro.cmd.address;

import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C 端 · 删除地址】逻辑删除（deleted=1，MyBatis-Plus updateById/deleteById 自动处理）。
 * 归属不是自己的 → "地址不存在"，和查不到走同一个报错，不泄露存在性。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ADDRESS_DELETE)
public class AddressDeleteCmd extends BaseAddressCmd {

    public AddressDeleteCmd(MemberAddressMapper mapper) {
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
        findOwned(id);                    // 归属校验：不是自己的直接抛
        mapper.deleteById(id);            // 逻辑删除
        return "已删除";
    }
}
