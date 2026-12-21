package com.mallpro.cmd.system;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysMenu;
import com.mallpro.mapper.system.SysMenuMapper;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.service.TokenGuardService;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 【平台 admin · 菜单新增/编辑】
 * id 空 = 新增，非空 = 编辑。菜单是平台资源（全库 tenant_id=0），
 * 所以用 requirePlatformAdmin() 把住——@MiniCmd(permission) 挡一层，
 * 命令层再挡一层（防御纵深，与 TenantCmd 一致）。
 * M1 检查表落地：
 *   - validate 全覆盖：名称/类型/路径/权限码/父菜单全部校验
 *   - 树形防环：parentId 不能是自己，也不能是自己的子孙（否则整棵子树从根上断掉）
 *   - 幂等：编辑不存在的 id 直接报"菜单不存在"，不新建
 *   - 响应脱敏：菜单本身无敏感字段；permission 是权限码，回显给超管没问题
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_MENU_SAVE, permission = "system:menu:list")
public class MenuSaveCmd extends BaseCmd {

    /** 权限码：小写字母/数字/冒号/短横线，与 @MiniCmd.permission 的写法一致 */
    private static final Pattern PERMISSION_PATTERN =
            Pattern.compile("^[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*)*$");

    private final SysMenuMapper menuMapper;
    private final SysUserMapper userMapper;
    private final TokenGuardService tokenGuard;

    public MenuSaveCmd(SysMenuMapper menuMapper, SysUserMapper userMapper,
                       TokenGuardService tokenGuard) {
        this.menuMapper = menuMapper;
        this.userMapper = userMapper;
        this.tokenGuard = tokenGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        require(params, "menuName");
        require(params, "menuType");

        String name = params.get("menuName").trim();
        if (name.length() < 1 || name.length() > 50) {
            throw new BizException("菜单名称长度需在 1~50 之间");
        }
        String type = params.get("menuType").trim();
        if (!("M".equals(type) || "C".equals(type) || "F".equals(type))) {
            throw new BizException("菜单类型只能是 M(目录) / C(菜单) / F(按钮)");
        }
        String permission = trimToNull(params.get("permission"));
        if (permission != null && !PERMISSION_PATTERN.matcher(permission).matches()) {
            throw new BizException("权限码格式不正确，示例：system:menu:list");
        }
        String path = trimToNull(params.get("path"));
        if (path != null && !path.startsWith("/") && !"F".equals(type)) {
            throw new BizException("菜单路径需以 / 开头");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        String idStr = trimToNull(params.get("id"));
        long parentId = parseLongOrDefault(params.get("parentId"), 0L);
        String type = params.get("menuType").trim();
        String permission = trimToNull(params.get("permission"));

        SysMenu menu;
        String oldPermission = null;
        if (idStr == null) {
            menu = new SysMenu();
            menu.setTenantId(0L);                 // 平台菜单，tenantId 永远从服务端定，禁从入参读
            menu.setCreatedAt(new Date());
        } else {
            long id;
            try {
                id = Long.parseLong(idStr);
            } catch (NumberFormatException e) {
                throw new BizException("id 必须是数字");
            }
            menu = menuMapper.selectById(id);
            if (menu == null) {
                throw new BizException("菜单不存在");
            }
            oldPermission = menu.getPermission();
            assertNoCycle(id, parentId);
        }

        // 权限码唯一（空值不参与）：编辑时排除自己
        if (permission != null) {
            LambdaQueryWrapper<SysMenu> w = new LambdaQueryWrapper<>();
            w.eq(SysMenu::getPermission, permission).eq(SysMenu::getDeleted, 0);
            if (menu.getId() != null) w.ne(SysMenu::getId, menu.getId());
            if (menuMapper.selectCount(w) > 0) {
                throw new BizException("权限码已被使用：" + permission);
            }
        }

        menu.setParentId(parentId);
        menu.setMenuName(params.get("menuName").trim());
        menu.setMenuType(type);
        menu.setPath(trimToNull(params.get("path")));
        menu.setComponent(trimToNull(params.get("component")));
        menu.setPermission(permission);
        menu.setIcon(trimToNull(params.get("icon")));
        menu.setSort(parseIntOrDefault(params.get("sort"), 0));
        menu.setVisible(parseIntOrDefault(params.get("visible"), 1));
        menu.setStatus(parseIntOrDefault(params.get("status"), 1));
        menu.setUpdatedAt(new Date());

        if (menu.getId() == null) {
            menuMapper.insert(menu);
        } else {
            menuMapper.updateById(menu);
            // 【权限变更即时生效】权限码变了（例如 system:user:list → 新码），
            // 持有该菜单的角色下用户旧 token 里的 permissions 已过时 → 撤销。
            // 只改名/排序不撤销，避免无谓踢人下线。
            if (!Objects.equals(oldPermission, permission)) {
                for (Long uid : userMapper.queryUserIdsByMenu(menu.getId())) {
                    tokenGuard.revokeAll("admin", uid);
                }
            }
        }
        return menu;
    }

    /**
     * 防环：把 id 的整棵子树找出来，parentId 落在其中就拒绝。
     * 例：改 id=1 时 parentId=3，而 3 是 1 的后代 —— 一旦改成功，
     * 1 → 3 → … → 1 成环，前端 el-tree 递归渲染会栈溢出。
     */
    private void assertNoCycle(long id, long parentId) {
        if (id == parentId) {
            throw new BizException("父菜单不能是自己");
        }
        List<SysMenu> all = menuMapper.selectList(
                new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getDeleted, 0));
        Set<Long> descendants = new HashSet<>();
        descendants.add(id);
        boolean growing;
        do {
            growing = false;
            for (SysMenu m : all) {
                if (m.getParentId() != null && descendants.contains(m.getParentId())
                        && descendants.add(m.getId())) {
                    growing = true;
                }
            }
        } while (growing);
        if (descendants.contains(parentId)) {
            throw new BizException("父菜单不能是自己的子菜单");
        }
    }

    private static String trimToNull(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        return s.trim();
    }

    private static long parseLongOrDefault(String s, long def) {
        if (s == null || s.trim().isEmpty()) return def;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            throw new BizException("数字格式不正确：" + s);
        }
    }

    private static int parseIntOrDefault(String s, int def) {
        if (s == null || s.trim().isEmpty()) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            throw new BizException("数字格式不正确：" + s);
        }
    }
}
