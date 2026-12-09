# C 端业主体系开发文档

> 整理日期：2026-12-03
> 对应三端体系的 C 端，与 admin 租户管理配套
> 设计依据：本体 `FEATURE_STATUS.md` §2.6（本体文档已合并进本目录）

---

## 〇、三端体系全景（2026-12-09 修订版）

> 这一节替代早期流传的一张截图。那张图里有两处过时断言：
> 「sys_tenant 无 CRUD 命令」「member_user 表不存在 / C 端完全缺失」——
> 两者都已在 2026-12-05 落地。图改成本文里的 Mermaid 源码，以后改图就是改文字。

```mermaid
flowchart TB
    A["平台 admin 端 · tenant_id = 0 · 超管<br/>管理所有租户：启停 / 配额（12-09 已实现）/ 全局用户<br/>命令：tenant:list/create/update/enable/disable"]
    L["一个租户 = 一个小区<br/>（小区内含商家账号，不是两套 tenant）"]
    B["商家端 · tenant_id = 1..N<br/>sys_user 后台账号 · 现有 shopadmin<br/>权限：商品/订单/秒杀/发货"]
    C["C 端 · member_user（业主）<br/>属于某个 tenant，同租户隔离<br/>权限：浏览商品/下单/秒杀/收货地址<br/>✅ 已实现（2026-12-05）"]

    A --> L
    L --> B
    L --> C
    C -->|"业主下单 → user_id 指向业主"| D["trade_order<br/>user_id = member_user.id<br/>user_type = member（防 ID 撞车）"]

    E["✅ 当前代码状态（2026-12-09 核实）"]
    F["• sys_tenant + 5 个 CRUD 命令 + Tenant.vue 已落地<br/>• member_user 表 + member.login/register + 地址六命令已落地<br/>• C 端和商家端共用 tenant_id，用 user_type 区分身份"]
    E --- F
```

### 配额硬拦（2026-12-09 补齐，图中"配额"不再是设计意图）

`sys_tenant` 新增两列，tenant:create/update 可读写，Tenant.vue 可编辑：

| 字段 | 含义 | 新租户默认 | 老租户迁移默认 |
|---|---|---|---|
| `max_users` | 后台账号（sys_user）上限 | 50 | 9999（不锁死） |
| `max_members` | 业主（member_user）上限 | 500 | 9999（不锁死） |

- **硬拦点**：`UserSaveCmd`（新增后台账号）和 `MemberRegisterCmd`（业主注册）创建前 COUNT 当前数量，`>=` 配额则 403。
- **平台豁免**：`tenant_id = 0` 是超管，完全不受配额限制。
- **配额为 NULL/0 不拦**：老数据兼容，`quota != null && quota > 0` 才检查。
- **调低不追溯**：允许把配额调到低于当前用量，只拦新增、不删已有账号——运维可以先调配额再清理超编。
- 迁移脚本：`backend/mall-server/src/main/resources/db/migration/tenant-quota.sql`
- 测试：`mall-system-server/.../TenantQuotaTest`（3 例，含平台豁免与 NULL 兼容）

> ⚠️ 测试放 system-server 是因为真分库后 `mall_server` 对 `sys_tenant` 只有 SELECT 权限，
> 构造"配额=1"的租户必须用有 CRUD 权限的 `mall_system` 账号。这也是分库隔离的正确表现。

**三处关键结论**（对应图里的连线与框）：

1. **一个租户 = 一个小区，小区内含商家账号**——不是"小区或商家二选一各建一个 tenant"。
   `member_user.tenant_id` 与 `sys_user.tenant_id` 指向同一条 `sys_tenant` 记录。
2. **C 端与商家端共用 `tenant_id`，靠 `user_type` 区分身份**。`BaseCmd.userType()`
   判 `"member".equals(...)`，后台登录不设该 claim → 视为 `admin`，零改动兼容。
3. **订单 `user_id` 指向业主，不是商户账号**。又因为 `sys_user.id` 和 `member_user.id`
   都从 1 自增，`trade_order` 额外带 `user_type` 防 ID 撞车（详见 §2.2）。

---

## 一、做了什么

新建独立 `member_user` 表（业主），与后台 `sys_user` 彻底分开；
新增 `member.login` / `member.register`；JWT 带 `userType=member`；
C 端业主可浏览商品/秒杀、下单、管理自己的地址；后台命令按白名单隔离。

---

## 二、核心设计判断

### 2.1 为什么独立表，不给 sys_user 加 user_type

- 后台账号有 RBAC（角色/菜单/权限），业主没有也不需要
- 登录逻辑、密码策略、生命周期都不同；混在一起会让权限校验处处要判断类型
- 本体 FEATURE_STATUS.md 已定这个约定（"独立表 + 独立登录"）

### 2.2 两套 ID 空间撞车问题（本轮最关键的坑）

后台 `sys_user.id` 和业主 `member_user.id` 都从 1 开始自增。
如果 `trade_order` 只存 `user_id`，那么 admin 的 id=1 和业主的 id=1
会看到对方的订单——这是严重越权。

**修复**：`trade_order` 新增 `user_type VARCHAR(10) DEFAULT 'admin'`，
所有按 user_id 归属的查询/更新都带上 user_type：

| 位置 | 改动 |
|---|---|
| `OrderCreateCmd` | 下单时写 `user_type = userType()` |
| `OrderListCmd` / `OrderDetailCmd` | 查询条件加 `eq(TradeOrder::getUserType, userType())` |
| `TradeOrderMapper.transition` | SQL 加 `AND user_type = #{userType}`，5 个调用点同步 |
| 秒杀消息 `SeckillOrderMessage` | 新增 `userType` 字段；老消息无此字段默认 admin，向前兼容 |
| `BaseCmd.userType()` / `isMember()` | 统一入口，未登录/空值按 admin 兼容 |

### 2.3 商家发货的语义修正

原来的 `OrderDeliverCmd` 用 `UserContext.getUserId()` 限制，
意思是"只能发自己的单"——但发货是商家操作**买家**订单，语义完全反了。
改为按 tenant 隔离：新增 `TradeOrderMapper.deliverByTenant(id, tenantId)`，
商家只能发本租户已支付的订单。

### 2.4 三端隔离：白名单 + 权限豁免

`AppController.dispatch` 增加两道关：

1. `MEMBER_ALLOWED` 白名单：member token 只能调 C 端命令
   （goods/cart/order/address/seckill 的读和自己订单的写）
2. **权限豁免**：白名单里的命令跳过 `@MiniCmd(permission)` 校验——
   因为业主没有后台权限标识，否则 `goods:list` 这类命令会误挡业主

商户 token 调 `tenant:create` 仍按权限注解 403；member token 调后台命令
按白名单 403（连命令名都不暴露）。

---

## 三、JWT 与登录

`JwtUtil.generateMember()` 签发带 `userType=member`、空 permissions、`roles=[member]` 的 token。
`JwtAuthFilter` 解析 claim 塞进 `LoginUser.userType`（新增字段）。
后台登录走原 `generate()`，不设 userType → 视为 admin，零改动。

前端 `api/member.js` 封装登录/注册；`Login.vue` 加 tab 切换管理后台/业主端，
C 端 token 同样存 `mall_token`（`request.js` 只读这一个 key），登录后跳 `/mall/home`。

---

## 四、验收记录

- `mvn test`：26/26 通过（新增 `MemberAuthTest` 3 个 + `MemberOrderIsolationTest` 1 个）
- `npm run build`：通过
- HTTP 端到端（8089）：
  - `member.register` → 200，响应不含 password
  - `member.login` → 200，JWT 带 userType=member
  - member 调 `goods:list` / `seckill:activity` → 200
  - member 调 `tenant:create` / `system:user:list` → 403
- 订单隔离测试：admin id=1 与 member id=1 各建一单，互相看不到；
  member 流转 admin 订单返回 0 行

---

## 五、文件清单

**新增**
- `entity/MemberUser.java`、`mapper/MemberUserMapper.java`
- `cmd/member/MemberLoginCmd.java`、`MemberRegisterCmd.java`
- `frontend/src/api/member.js`
- 本文档

**修改**
- `schema.sql`（member_user 表 + trade_order.user_type 列）
- `entity/TradeOrder.java`、`mapper/TradeOrderMapper.java`
- `cmd/BaseCmd.java`（userType()/isMember()）
- `cmd/order/` 5 个命令（归属带类型）
- `cmd/seckill/SeckillCmd.java`、`mq/SeckillOrderMessage.java`、`service/SeckillOrderCreationService.java`
- `security/LoginUser.java`、`JwtUtil.java`、`JwtAuthFilter.java`
- `config/AppController.java`（白名单 + 权限豁免）
- `common/ServiceCodes.java` / 前端 `codes.js`（各 +2 常量）
- `frontend/src/views/Login.vue`

---

## 六、边界与后续

- C 端业主登录后没有独立菜单体系，`/mall/*` 页面复用既有响应式布局
- 地址域 6 个 `address:*` 命令、Checkout 下单挂地址、发货前改地址均已落地，
  见 §七~§九与《收货地址变更说明.md》，原「空头支票」断点已闭环
- 停用租户已联动禁登录（2026-12-05）：`TenantAccessGuard` 同时守
  `member.login` / `auth.login` / `JwtAuthFilter` 旧 token 三处，平台 tenant_id=0 豁免
- 真正的三端 UI 分离（业主独立 Layout/域名）未做；当前是同一 Vue 应用 + 两套 Layout

---

## 七、收货地址域（2026-12-03 已落地）

原「六」中记录的 address 断点已补齐：

**后端**（`cmd/address/` 六命令 + 共享基类 `BaseAddressCmd`）：
- `address:add` 第一条自动默认、勾默认时先清后设、上限 20 条、`@Transactional`
- `address:list` 默认排最前、只查自己
- `address:detail` / `address:update` / `address:delete` / `address:setDefault`
  统一走 `findOwned()` 归属校验：别人的 id 一律"地址不存在"，不泄露存在性
- `BaseCmd.requireMember()`：地址命令仅业主身份可用（挡 admin token 混入，
  否则 sys_user.id 会被当 member_user.id 读写错行）

**表**：`member_address`（user_id → member_user.id，KEY idx_member，
默认地址唯一由命令层"先清后设"保证，表上不加唯一约束——允许 0 条默认）。
建表在 schema.sql，存量库走 `db/migration/member-address.sql`。

**前端**：`api/address.js` + `views/mall/Address.vue`（卡片 + 弹窗表单）、
路由 `/mall/address`、MallLayout PC 导航和手机 TabBar 均加入口。

**验证**：`mvn test` 33/33（新增 MemberAddressCmdTest：默认唯一/跨业主拒绝/
admin 403/上限 20）、`npm run build`、HTTP 冒烟 8 项通过。

**遗留**：原写的「Checkout 未联动地址」已于 2026-12-03 当天补完
（trade_order 加 address_id + receiver/phone/address_detail 快照，Checkout 选地址、订单明细展示）；
随后又补了 `order:updateAddress`（发货前可改/补挂地址）。本域无遗留，详见《收货地址变更说明.md》。
