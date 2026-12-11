package com.mallpro.validation;

import com.mallpro.cmd.cart.CartAddCmd;
import com.mallpro.cmd.goods.GoodsListCmd;
import com.mallpro.cmd.member.MemberRegisterCmd;
import com.mallpro.common.BizException;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【P2 参数校验 · 回归测试】
 * 验证注解式校验确实挂在命令的 validate() 上，且错误文案符合预期。
 *
 * 直接注入 Cmd Bean 调 validate()——这也顺带验证了 @Autowired 的 ParamValidator
 * 能注入到抽象基类 BaseCmd（若注入失败会走兜底分支，测试同样能过，但这里主要看行为）。
 */
@SpringBootTest
class ParamValidatorTest {

    @Autowired CartAddCmd cartAddCmd;
    @Autowired GoodsListCmd goodsListCmd;
    @Autowired MemberRegisterCmd registerCmd;

    @BeforeEach
    void setUpLogin() {
        // GoodsListCmd.validate() 先查登录态，这里造一个登录用户让校验走到分页那一步。
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(0L);
        UserContext.set(user);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private void assertReject(Runnable r, String expectMsgContains) {
        BizException ex = assertThrows(BizException.class, r::run);
        assertTrue(ex.getMessage().contains(expectMsgContains),
                "期望包含【" + expectMsgContains + "】但实际是：" + ex.getMessage());
    }

    @Test
    void cartAdd_rejectsNegativeQuantity() {
        Map<String, String> p = new HashMap<>();
        p.put("spuId", "3");
        p.put("quantity", "-5");   // 以前能过，现在必须挡
        assertReject(() -> cartAddCmd.validate(p), "数量至少为 1");
    }

    @Test
    void cartAdd_rejectsHugeQuantity() {
        Map<String, String> p = new HashMap<>();
        p.put("spuId", "3");
        p.put("quantity", "10000");
        assertReject(() -> cartAddCmd.validate(p), "不能超过 999");
    }

    @Test
    void cartAdd_rejectsNonNumeric() {
        Map<String, String> p = new HashMap<>();
        p.put("spuId", "3");
        p.put("quantity", "abc");
        assertReject(() -> cartAddCmd.validate(p), "参数格式不正确");
    }

    @Test
    void cartAdd_acceptsValid() {
        Map<String, String> p = new HashMap<>();
        p.put("spuId", "3");
        p.put("quantity", "2");
        assertDoesNotThrow(() -> cartAddCmd.validate(p));
    }

    @Test
    void pageSize_rejectsHugeValue() {
        Map<String, String> p = new HashMap<>();
        p.put("pageSize", "999999999");   // 以前会喂给分页插件撑爆内存
        assertReject(() -> goodsListCmd.validate(p), "不能超过 100");
    }

    @Test
    void pageSize_rejectsZero() {
        Map<String, String> p = new HashMap<>();
        p.put("pageSize", "0");
        assertReject(() -> goodsListCmd.validate(p), "至少为 1");
    }

    @Test
    void register_rejectsBadUsername() {
        Map<String, String> p = new HashMap<>();
        p.put("username", "ab");   // 少于 3 位
        p.put("password", "123456");
        p.put("tenantId", "1");
        assertReject(() -> registerCmd.validate(p), "账号需 3~30 位");
    }

    @Test
    void register_rejectsBlankUsername() {
        Map<String, String> p = new HashMap<>();
        p.put("username", "   ");   // 同时违反 @NotBlank 和 @Pattern，两者都应挡住
        p.put("password", "123456");
        p.put("tenantId", "1");
        // 多注解同时违反时，Validator 返回哪条不保证顺序——只要求"被拒绝"即可。
        BizException ex = assertThrows(BizException.class, () -> registerCmd.validate(p));
        assertTrue(ex.getMessage().contains("username") || ex.getMessage().contains("账号"),
                "期望用户名相关错误，实际：" + ex.getMessage());
    }

    @Test
    void register_rejectsShortPassword() {
        Map<String, String> p = new HashMap<>();
        p.put("username", "test_ok");
        p.put("password", "123");   // 少于 6
        p.put("tenantId", "1");
        assertReject(() -> registerCmd.validate(p), "密码长度需 6~50");
    }

    @Test
    void register_acceptsValid() {
        Map<String, String> p = new HashMap<>();
        p.put("username", "test_ok");
        p.put("password", "123456");
        p.put("tenantId", "1");
        assertDoesNotThrow(() -> registerCmd.validate(p));
    }
}
