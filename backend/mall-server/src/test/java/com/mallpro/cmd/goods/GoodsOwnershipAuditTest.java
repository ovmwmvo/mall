package com.mallpro.cmd.goods;

import com.mallpro.common.BizException;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 【A01 归属覆盖审计 · 商品域回归】
 *
 * 修复前：GoodsSaveCmd 直接接受前端 tenantId 参数，且编辑按 id 无租户归属校验，
 * 商户管理员可跨租户写商品。修复后：
 *   - 非平台租户的 tenantId 强制取服务端上下文，忽略入参；
 *   - 编辑按 id 查目标并校验归属，跨租户统一 404「商品不存在」；
 *   - 业主 token 403（与 MEMBER_ALLOWED 形成双保险）；
 *   - 平台 tenant 0 仍可跨租户指定 tenantId。
 */
@SpringBootTest(properties = "mall.system-server.base-url=http://127.0.0.1:1")
class GoodsOwnershipAuditTest {

    @Autowired private GoodsSaveCmd saveCmd;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long createdId;

    @AfterEach
    void tearDown() {
        if (createdId != null) jdbcTemplate.update("DELETE FROM goods_spu WHERE id = ?", createdId);
        jdbcTemplate.update("DELETE FROM goods_spu WHERE name LIKE 'a01audit-%'");
        UserContext.clear();
        TenantContext.clear();
        createdId = null;
    }

    @Test
    void tenantIdIsServerDrivenAndCrossTenantEditRejected() {
        loginAs(1L, "shop_admin", null);
        String name = "a01audit-" + System.nanoTime();
        @SuppressWarnings("unchecked")
        GoodsSpu spu = (GoodsSpu) saveCmd.doCmd(Map.of("name", name, "price", "9.90",
                "stock", "5", "tenantId", "2"));   // 伪造 tenantId=2
        createdId = spu.getId();
        assertEquals(1L, spu.getTenantId(), "非平台租户必须忽略入参 tenantId");

        // 平台超管造一个 tenant 2 的商品，tenant 1 管理员不得编辑
        loginAs(0L, "super_admin", null);
        @SuppressWarnings("unchecked")
        GoodsSpu other = (GoodsSpu) saveCmd.doCmd(Map.of("name", name + "-t2", "tenantId", "2"));
        Long otherId = other.getId();
        assertEquals(2L, other.getTenantId(), "平台可指定目标租户");

        loginAs(1L, "shop_admin", null);
        BizException ex = assertThrows(BizException.class, () -> saveCmd.doCmd(Map.of(
                "id", String.valueOf(otherId), "name", "被篡改", "price", "0.01")));
        assertEquals(404, ex.getCode());
        assertTrue(ex.getMessage().contains("商品不存在"), "实际文案：" + ex.getMessage());
        assertEquals(name + "-t2", jdbcTemplate.queryForObject(
                "SELECT name FROM goods_spu WHERE id = ?", String.class, otherId));
        jdbcTemplate.update("DELETE FROM goods_spu WHERE id = ?", otherId);
    }

    @Test
    void memberTokenCannotWriteGoods() {
        loginAs(1L, null, "member");
        BizException ex = assertThrows(BizException.class, () -> saveCmd.validate(Map.of("name", "业主改价")));
        assertEquals(403, ex.getCode());
        assertTrue(ex.getMessage().contains("后台账号"), "实际文案：" + ex.getMessage());
    }

    private void loginAs(Long tenantId, String role, String userType) {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(tenantId);
        user.setUsername("tester");
        user.setRoles(role == null ? List.of() : List.of(role));
        user.setPermissions(List.of());
        user.setUserType(userType);
        UserContext.set(user);
        TenantContext.set(tenantId);
    }
}
