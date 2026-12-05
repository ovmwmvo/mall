# M1 收货地址域落地检查表

> 整理日期：2026-12-03
> 对应：`SECURITY_HARDENING.md` §5-M1（随每个功能顺手做的 7 条检查表）
> 这是 M1 检查表的第三个载体（前两个：订单/购物车域、秒杀域）。
> `BaseCmd.maskPhone()` 的注释很早就为地址域留了位置，本轮兑现。

---

## 0. 检查表（7 条逐条落地）

| # | 检查项 | 本轮落点 | 状态 |
|---|---|---|---|
| ① | `validate()` 覆盖所有入参 | 收货人中文/字母正则、手机号 `1[3-9]\d{9}`、省市区/详细地址限长、邮编 6 位、`isDefault` 枚举白名单、`requestNo` 格式 | 已验收 |
| ② | 归属强制 `user_id = 当前用户` | 6 个 Cmd 的查询、UPDATE、DELETE 全部带 `user_id`；`userId` 只取 `UserContext`，M0 闸门已拒收 | 已验收 |
| ③ | 金额取数据库价 | 本域不涉及金额（不适用）；订单/秒杀域仍只取库表价 | 不适用 |
| ④ | 写操作有幂等键 | `add` 用 `requestNo` → `uk_user_idem(tenant_id,user_id,idempotent_key)`；`setDefault`/`update` 重复执行天然幂等 | 已验收 |
| ⑤ | 状态流转符合状态机 | `AddressDefaultPolicy` 集中定义 1/NULL 语义；单默认由 `uk_user_default` 唯一索引保证，并发不靠应用层加锁 | 已验收 |
| ⑥ | `@MiniCmd(permission=...)` | 6 个 Cmd 全部声明 `order:list`（seed 已有，不改权限数据） | 已验收 |
| ⑦ | 响应脱敏 | 列表/详情/新增/修改统一走 `maskPhone()` → `139****0000`；无 `userId`/`idempotentKey`/`tenantId` | 已验收 |

---

## 1. 单默认地址的实现取舍

`default_flag` 存 **1（默认）或 NULL（非默认）**，而不是 1/0：

```sql
UNIQUE KEY uk_user_default (tenant_id, user_id, default_flag)
```

MySQL 唯一索引忽略多个 NULL，所以这条索引天然保证「一个用户最多一个默认地址」，
不需要「先 UPDATE 清旧默认、再设新默认」那种并发下会打架的应用层逻辑。
切换默认时仍在事务里先清旧值再设新值，但唯一索引是最后一道保险。

`add` 的幂等快路径很重要：同 `requestNo` 已提交时**直接返回、不做任何写操作**，
否则「想设默认但重复提交」会先清掉旧默认、再因唯一键冲突插入失败，留下不一致状态。
并发重提撞键的分支也做了恢复：把第一次的地址重新设为默认。

---

## 2. 新增文件

| 文件 | 作用 |
|---|---|
| `entity/UserAddress.java` | 地址实体，`defaultFlag` 用 1/NULL |
| `mapper/UserAddressMapper.java` | 纯 BaseMapper，租户条件交给插件 |
| `cmd/address/AddressDefaultPolicy.java` | M1-5 默认地址规则集中定义 |
| `cmd/address/AddressAddCmd.java` | 新增 + 幂等 + 默认地址快路径 |
| `cmd/address/AddressListCmd.java` | 我的地址（归属 + 脱敏 + 分页封顶） |
| `cmd/address/AddressDetailCmd.java` | 详情（归属 404 + 脱敏） |
| `cmd/address/AddressUpdateCmd.java` | 修改（id + user_id CAS） |
| `cmd/address/AddressDeleteCmd.java` | 逻辑删除（只删自己的） |
| `cmd/address/AddressSetDefaultCmd.java` | 切换默认（事务 + 幂等） |
| `frontend/src/views/address/List.vue` | 真实地址管理页（列表/新增/设默认/删除） |

改动：`schema.sql` / `data.sql`（新表 + 2 条种子）、`router/index.js`、`layout/index.vue`（菜单项）。

---

## 3. 验收结果（2026-12-03，8090 实例）

11/11 PASS：列表 2 条且脱敏（`139****0000` / `137****0001`）；详情脱敏；
新增地址成功；同 `requestNo` 重提返回同一 `addressId`；新增默认地址后全表只有一个默认；
`setDefault` 切换成功且重复调用幂等；`update` 成功且脱敏；
**同租户 user=999 查他人的 addressId=1 → `code=404`**；非法手机号 → 400；不存在的地址 → 404。

> 注意：业务错误返回 HTTP 200 + JSON `code=404`，验收时必须解析 body，不能只看 HTTP 状态码。

**踩坑**：`LambdaQueryWrapper` 没有 `set()` 方法，UPDATE 必须用 `LambdaUpdateWrapper`
（编译期报错，三处已修）。这和 M1 订单域用对的那套保持一致。

**清理**：地址测试数据全部删除，种子地址恢复初始默认标记（id=1 默认、id=2 非默认），
库存/订单/活动与上一轮保持一致，8090 实例已停。
