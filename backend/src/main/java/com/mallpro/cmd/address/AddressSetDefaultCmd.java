package com.mallpro.cmd.address;

import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberAddress;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 【C 端 · 设默认地址】
 *
 * "先清后设"两条 UPDATE 必须原子：清了旧默认、设新默认失败的话，
 * 业主会一条默认地址都没有。@Transactional 保证要么都成、要么都回滚。
 * 归属校验照旧：别人的地址 id 报"地址不存在"。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ADDRESS_SET_DEFAULT)
public class AddressSetDefaultCmd extends BaseAddressCmd {

    public AddressSetDefaultCmd(MemberAddressMapper mapper) {
        super(mapper);
    }

    @Override
    public void validate(Map<String, String> params) {
        super.validate(params);
        requireLong(params, "id");
    }

    @Override
    @Transactional
    public Object doCmd(Map<String, String> params) {
        long id = Long.parseLong(params.get("id"));
        MemberAddress address = findOwned(id);

        if (address.getIsDefault() != null && address.getIsDefault() == 1) {
            return address;               // 已是默认，幂等返回
        }

        long userId = UserContext.getUserId();
        mapper.clearDefault(userId, id);  // 第一步：清掉旧默认（排除自己）
        address.setIsDefault(1);
        mapper.updateById(address);       // 第二步：设新默认
        return mapper.selectById(id);
    }
}
