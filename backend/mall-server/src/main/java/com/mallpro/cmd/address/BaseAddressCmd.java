package com.mallpro.cmd.address;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.common.BizException;
import com.mallpro.entity.MemberAddress;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.security.UserContext;

import java.util.Map;

/**
 * 【C 端收货地址 · 命令基类】
 *
 * 地址命令的公共逻辑都在这：
 *   1. requireMember()    —— 必须是 C 端业主 token（挡后台 admin 混用）
 *   2. findOwned(id)      —— 按 id 查地址并校验归属：user_id 必须等于当前业主，
 *                            否则视同"不存在"。这是水平越权的关键防线：
 *                            拿别人的地址 id 来改/删/设默认，一律 404 掉，
 *                            不暴露"这条地址存在但不属于你"。
 *   3. validateAddress()  —— 收货人/手机号/省市区/详细地址的字段校验，新增和编辑共用。
 */
public abstract class BaseAddressCmd extends BaseCmd {

    protected final MemberAddressMapper mapper;

    protected BaseAddressCmd(MemberAddressMapper mapper) {
        this.mapper = mapper;
    }

    /** 收货地址上限：防止恶意刷表。教学项目取 20，够用。 */
    protected static final int MAX_ADDRESS_COUNT = 20;

    @Override
    public void validate(Map<String, String> params) {
        requireMember();
    }

    /** 手机号格式：11 位数字、1 开头。教学级正则，够用。 */
    protected void validatePhone(String phone) {
        if (phone == null || !phone.matches("1\\d{10}")) {
            throw new BizException("手机号格式不正确");
        }
    }

    /** 共用字段校验：新增/编辑都走这里。 */
    protected void validateAddressFields(Map<String, String> params) {
        String receiver = trim(params.get("receiver"));
        if (receiver == null || receiver.length() < 2 || receiver.length() > 20) {
            throw new BizException("收货人姓名长度需 2~20");
        }
        validatePhone(params.get("phone"));
        require(params, "province");
        require(params, "city");
        require(params, "district");
        String detail = trim(params.get("detail"));
        if (detail == null || detail.length() < 2 || detail.length() > 100) {
            throw new BizException("详细地址长度需 2~100");
        }
    }

    /**
     * 按 id 查"属于当前业主"的地址。
     * 查不到、或 user_id 不是当前业主 → 统一报"地址不存在"。
     */
    protected MemberAddress findOwned(long id) {
        MemberAddress address = mapper.selectById(id);
        if (address == null
                || address.getUserId() == null
                || !address.getUserId().equals(UserContext.getUserId())) {
            // 404 而不是默认的 500：这是「资源不存在/不是你的」，不是系统异常
            throw new BizException(404, "地址不存在");
        }
        return address;
    }

    /** null 安全的 trim。 */
    protected String trim(String s) {
        return s == null ? null : s.trim();
    }
}
