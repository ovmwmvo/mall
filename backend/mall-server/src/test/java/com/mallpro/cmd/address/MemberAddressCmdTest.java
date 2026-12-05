package com.mallpro.cmd.address;

import com.mallpro.common.BizException;
import com.mallpro.entity.MemberAddress;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【C 端收货地址】核心不变量：
 *   1. 默认地址最多一条（先清后设）；
 *   2. 归属隔离：别人的地址 id 改/删/设默认一律"地址不存在"；
 *   3. 只允许业主身份（admin token 被挡在 validate）。
 */
@SpringBootTest
class MemberAddressCmdTest {

    private static final long MEMBER_A = 999001L;   // 独立 user_id，避开真实业主
    private static final long MEMBER_B = 999002L;
    private static final long TENANT = 1L;

    @Autowired private MemberAddressMapper addressMapper;
    @Autowired private AddressAddCmd addCmd;
    @Autowired private AddressUpdateCmd updateCmd;
    @Autowired private AddressDeleteCmd deleteCmd;
    @Autowired private AddressSetDefaultCmd setDefaultCmd;
    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldCrudAndKeepSingleDefault() {
        login(MEMBER_A);

        // 第一条地址自动成为默认
        MemberAddress first = add("张三", "1");
        assertEquals(1, first.getIsDefault());

        // 第二条不设默认
        add("张三公司", "0");
        assertEquals(2, addressMapper.listByUser(MEMBER_A).size());

        // 第三条勾选默认 → 默认搬家，全局仍只有一条
        MemberAddress third = add("张三老家", "1");
        List<MemberAddress> list = addressMapper.listByUser(MEMBER_A);
        assertEquals(3, list.size());
        assertEquals(1, list.stream().filter(a -> a.getIsDefault() == 1).count());
        assertEquals(third.getId(), list.get(0).getId());   // 默认排最前

        // setDefault：把第一条设回默认，第三条自动清
        setDefaultCmd.doCmd(params("id", String.valueOf(first.getId())));
        list = addressMapper.listByUser(MEMBER_A);
        assertEquals(1, list.stream().filter(a -> a.getIsDefault() == 1).count());
        assertEquals(first.getId(), list.get(0).getId());

        // 幂等：再设一次不报错、不产生第二条默认
        setDefaultCmd.doCmd(params("id", String.valueOf(first.getId())));
        assertEquals(1, addressMapper.listByUser(MEMBER_A)
                .stream().filter(a -> a.getIsDefault() == 1).count());

        // 编辑：改收货人 + 手机号
        Map<String, String> edit = addressParams("李四", "0");
        edit.put("id", String.valueOf(first.getId()));
        MemberAddress updated = (MemberAddress) updateCmd.doCmd(edit);
        assertEquals("李四", updated.getReceiver());

        // 删除：逻辑删除，列表只剩 2 条
        deleteCmd.doCmd(params("id", String.valueOf(first.getId())));
        assertEquals(2, addressMapper.listByUser(MEMBER_A).size());
        assertNull(addressMapper.selectById(first.getId()));   // 逻辑删除后 selectById 查不到
    }

    @Test
    void shouldRejectCrossMemberAccess() {
        login(MEMBER_A);
        MemberAddress a1 = add("张三", "1");
        long targetId = a1.getId();

        // 换成业主 B：看不到、改不了、删不了、设不了默认
        login(MEMBER_B);
        assertEquals(0, addressMapper.listByUser(MEMBER_B).size());

        Map<String, String> edit = addressParams("黑客", "0");
        edit.put("id", String.valueOf(targetId));
        assertThrows(BizException.class, () -> updateCmd.doCmd(edit));

        assertThrows(BizException.class,
                () -> deleteCmd.doCmd(params("id", String.valueOf(targetId))));
        assertThrows(BizException.class,
                () -> setDefaultCmd.doCmd(params("id", String.valueOf(targetId))));

        // A 的地址原封不动
        login(MEMBER_A);
        assertNotNull(addressMapper.selectById(targetId));
    }

    @Test
    void shouldBlockAdminToken() {
        // admin（后台账号）调地址命令 → validate 阶段直接 403
        LoginUser admin = new LoginUser();
        admin.setUserId(1L);
        admin.setTenantId(0L);
        admin.setUserType("admin");
        admin.setRoles(List.of("super_admin"));
        UserContext.set(admin);
        TenantContext.set(0L);

        BizException e = assertThrows(BizException.class,
                () -> addCmd.validate(addressParams("后台账号", "1")));
        assertEquals(403, e.getCode());
    }

    @Test
    void shouldEnforceMaxCount() {
        login(MEMBER_A);
        for (int i = 0; i < 20; i++) add("张三" + i, "0");
        // 已有 20 条 → 第 21 条被拒
        assertThrows(BizException.class, () -> add("张三20", "0"));
    }

    // ---------- 工具 ----------

    private MemberAddress add(String receiver, String isDefault) {
        Map<String, String> p = addressParams(receiver, isDefault);
        return (MemberAddress) addCmd.doCmd(p);
    }

    private Map<String, String> addressParams(String receiver, String isDefault) {
        Map<String, String> p = new HashMap<>();
        p.put("receiver", receiver);
        p.put("phone", "13800001111");
        p.put("province", "广东省");
        p.put("city", "深圳市");
        p.put("district", "南山区");
        p.put("detail", "科技园南路 88 号");
        p.put("isDefault", isDefault);
        return p;
    }

    private Map<String, String> params(String k, String v) {
        Map<String, String> p = new HashMap<>();
        p.put(k, v);
        return p;
    }

    private void login(long userId) {
        LoginUser user = new LoginUser();
        user.setUserId(userId);
        user.setTenantId(TENANT);
        user.setUserType("member");
        user.setRoles(List.of("member"));
        UserContext.set(user);
        TenantContext.set(TENANT);
    }
}
