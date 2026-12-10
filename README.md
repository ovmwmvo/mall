# mall-pro-learn — 从零手写陪练项目

这是 `mall-pro` 的填空练习版：**目录和配置齐全，业务代码只留注释和 TODO，由你自己填**。
原项目 `D:\file_java\mall-pro\` 是参考答案，卡住了可以看，但先自己写。

> ⚠️ **前端已拆成两个独立应用（2026-12-10）**
> 启动请去 [`frontend-admin/`](frontend-admin/)（平台+商户后台，5174）或
> [`frontend-mall/`](frontend-mall/)（业主商城，5175）。
> 下文第 3 期里 `cd frontend` 是**历史填空步骤**——`frontend/` 已弃用，见
> [`frontend/DEPRECATED.md`](frontend/DEPRECATED.md)。
> 当前启动方式以 [`docs/deploy/STARTUP.md`](docs/deploy/STARTUP.md) §3 为准；
> 拆分设计见 [`docs/三端UI拆分说明.md`](docs/三端UI拆分说明.md)。

## 环境隔离（重要）

| 项目 | 端口 | 数据库 |
| --- | --- | --- |
| 原 mall-pro（参考答案） | 后端 8088 / 前端 5173 | `mall_pro` |
| **本练习项目** | 后端 **8089** / 前端 **5174** | **`mall_pro_learn`** |

两个项目可以同时跑，互不干扰。注意别把端口/库名写串了。

## 开始之前：初始化数据库（只做一次）

**PowerShell（你当前终端）**——PowerShell 不支持 `<` 重定向，要用 `source`：
```powershell
mysql -uroot -p123456 -e "source D:/file_java/mall-pro-learn/backend/src/main/resources/db/schema.sql"
mysql -uroot -p123456 -D mall_pro_learn -e "source D:/file_java/mall-pro-learn/backend/src/main/resources/db/data.sql"
```
注意第二条要加 `-D mall_pro_learn`：schema.sql 里有 `USE` 语句会自己切库，data.sql 没有，
不指定库会报 `ERROR 1046 (3D000): No database selected`。

**Git Bash**（如果开的是 bash 终端，原来那套可用）：
```bash
mysql -uroot -p123456 < backend/src/main/resources/db/schema.sql
mysql -uroot -p123456 < backend/src/main/resources/db/data.sql
```

脚本已从原项目复制，只改了库名。里面的初始数据：`admin/123456`（租户0，超管）、
`shopadmin/123456`（租户1，商户）；第 6 期补充了 `seckill_activity` 建表语句和一条手机秒杀活动（199 元 / 100 件）。

## 练习步骤（每步跑通再往下）

### 第 1 步：地基（App + R + BizException + GlobalExceptionHandler）
先填这 4 个文件，每个文件的注释里写了要写什么和提示：

- `App.java` — 启动类
- `common/R.java` — 统一返回 `R{code,msg,data}`
- `common/BizException.java` — 业务异常
- `common/GlobalExceptionHandler.java` — 全局异常兜底

**验证**：打包启动，看到 `Tomcat started on port 8089` 即成功。
```bash
# Git Bash 里 mvn 要用 PowerShell 调 mvn.cmd；这里给出 PowerShell 命令
mvn.cmd -f backend/pom.xml -q -DskipTests package
java -jar backend/target/mall-pro-learn-backend-0.0.1.jar --server.port=8089
```

### 第 2 步：Cmd 体系 + 登录闭环（骨架已建好，共 20 个文件）

**建议填写顺序**（前面依赖后面，按序填 IDEA 少一片红）：

1. **接口/注解/对象**（照结构敲）：`cmd/Cmd.java`、`cmd/MiniCmd.java`、
   `security/LoginUser.java`、`entity/SysUser.java`
2. **上下文**：`tenant/TenantContext.java`、`security/UserContext.java`
3. **公共工具**：`cmd/BaseCmd.java`、`cmd/CmdRegistry.java`
4. **安全链**：`security/JwtUtil.java`、`security/JwtAuthFilter.java`、
   `config/SecurityConfig.java`
5. **数据访问**：`mapper/SysUserMapper.java`
6. **命令类**：`cmd/system/LoginCmd.java`、`cmd/system/WhoAmICmd.java`
7. **统一入口**：`config/AppController.java`（最后填，它依赖前面所有东西）

填到第 7 步后打包启动，验证登录闭环：
```bash
# 登录拿 token
curl -s -X POST "http://localhost:8089/app/auth.login" -d "username=admin&password=123456"
# 带 token 访问 whoami（把 <token> 换成上一步返回的）
curl -s -H "Authorization: Bearer <token>" "http://localhost:8089/app/auth.whoami"
```
不带 token 访问 whoami 应返回 `{"code":401,...}`，带 token 返回用户信息——这条链通了就成功。

**进阶（登录后回来填）**：事件链 5 个文件 `event/RequestEvent.java`、
`event/AuditListener.java`、`event/PerfListener.java`、`entity/SysAuditLog.java`、
`mapper/AuditLogMapper.java`。填之前先去 `App.java` 加 `@EnableAsync`，
再在 `AppController.dispatch()` 里加 `publisher.publishEvent(...)`（注释里写了）。
完成后每次请求会异步写一条 `sys_audit_log`。

**本步关键概念**：命令模式（serviceCode 字符串 → Cmd 对象）、JWT 无状态认证、
ThreadLocal 上下文与 `finally clear()`、BCrypt 密码比对、RBAC 三表 JOIN。

### 第 3 步：前端登录链 + 权限菜单（骨架已建好，6 个文件要填）

**建议填写顺序**（和后端一样，依赖从前往后）：

1. `App.vue` —— 根组件，只放一个 `<router-view />`
2. `main.js` —— 应用装配（createApp → use 插件 → mount）
3. `api/request.js` —— 统一请求管道（四块：实例、请求拦截、响应拦截、call）
4. `api/auth.js` —— 两个 API 函数（login / whoami）
5. `router/index.js` —— 路由表 + 守卫
6. `store/user.js` —— Pinia 用户状态（state + 四个 action）
7. `views/Login.vue` —— 登录页（模板已给，填 script setup）
8. `layout/index.vue` —— 主布局（菜单 + 顶栏 + 第二个 router-view）

6 个占位页面（Dashboard / system/User / Role / goods/List / order/List / seckill/Config）
**已经写好不用填**，只是让路由和菜单有东西渲染。

**启动前端**（后端 8089 要保持运行）：
```bash
cd frontend
NODE_OPTIONS= npm install --cache ./.npm-cache
NODE_OPTIONS= npx vite --host 0.0.0.0
```
打开 http://localhost:5174，用 admin/123456 登录。验证：
- 登录后跳转到首页，侧边栏显示 6 个菜单（admin 是超管）
- 换 shopadmin/123456 登录，侧边栏只有 3 个菜单（商品/订单/秒杀）
- 按 F5 刷新页面，登录态不丢（restore() 调 whoami 恢复）
- 退出按钮回到登录页

**本步关键概念**：SPA 单页应用、路由懒加载、全局守卫、Pinia store、
axios 拦截器（JWT 注入 / R 拆封）、ES6 箭头函数与默认参数、`v-if` 权限菜单。

### 第 4 期 C1：用户管理 CRUD（骨架已建好，8 个文件要填）

**后端 6 个**：
1. `config/MybatisPlusConfig.java` —— 分页插件（不配的话 selectPage 不分页）
2. `common/PageResult.java` —— 分页信封 `{records,total,current,size}` + `of()` 工厂
3. `cmd/system/UserListCmd.java` —— 分页列表（含多租户隔离 + 模糊搜索）
4. `cmd/system/UserSaveCmd.java` —— 新增/编辑合一（id 空=新增，非空=编辑）
5. `cmd/system/UserDeleteCmd.java` —— 删除（逻辑删除，实际是 UPDATE deleted=1）
6. `cmd/system/UserResetPwdCmd.java` —— 重置密码为 123456（BCrypt 加密）

**前端 2 个**：
7. `api/system.js` —— 四个 serviceCode 封装
8. `views/system/User.vue` —— 模板已写好（表格+分页+弹窗），只填 script setup

**填写顺序**：后端 6 个从前往后 → 打包启动 → 前端 2 个 → 刷新页面验证。

**验证清单**：
- admin 登录 → 用户管理页显示用户列表（admin、shopadmin）
- 点新增用户 → 填表单保存 → 列表出现新用户
- 点编辑改昵称 → 保存后列表更新
- 点重置密码 → 用新密码 123456 能登录
- 点删除 → 用户从列表消失（查库发现 deleted=1，数据还在）

**本步关键概念**：MyBatis-Plus 分页插件、LambdaQueryWrapper（方法引用防写错列名）、
逻辑删除、`@MiniCmd` 一个 serviceCode 一个命令、Element Plus 表格/分页/弹窗、`reactive` 对象。

**C1 已完成的三个增强**：删除保护（不能删自己/超管）、自定义密码修改、
新增用户自动分配 normal_user 角色。详见 `docs/RBAC设计文档.md`。

### 第 4 期 C2 后端：角色管理 + 分配菜单权限（骨架已建好，10 个文件）

**实体 3 个**：`entity/SysRole.java`、`entity/SysMenu.java`、`entity/SysRoleMenu.java`
**Mapper 3 个**：`mapper/SysRoleMapper.java`（findByUserId）、`mapper/SysMenuMapper.java`
（queryMenuIdsByRole）、`mapper/SysRoleMenuMapper.java`（继承 BaseMapper 即可）
**命令 4 个**：
1. `cmd/system/RoleListCmd.java` —— 角色分页（照 UserListCmd 抄）
2. `cmd/system/RoleSaveCmd.java` —— 新增/编辑角色
3. `cmd/system/MenuListCmd.java` —— 菜单列表（给分配弹窗的树用）
4. `cmd/system/RoleAssignMenuCmd.java` —— ★ 核心：先删后插维护 sys_role_menu，
   加 `@Transactional` 保证原子性，禁止改超管权限

**填写顺序**：3 实体 → 3 Mapper → 4 命令（RoleAssignMenuCmd 最后，依赖前面全部）。

**验证清单**（后端打包后用 curl 或等前端）：
- 角色列表分页 + 多租户隔离
- 新增角色 → 出现在列表
- 分配菜单：给 normal_user(role_id=3) 分配 `menuIds=11,21` → 查 sys_role_menu 有两条
- newguy 重新登录 → permissions 含 goods:list、order:list → 菜单显示
- 试图改超管权限 → 403

**本步关键概念**：`@Transactional` 事务原子性（先删后插必须一起成功/回滚）、
树形结构 parent_id、多对多关联维护、`sys_role_menu` 才是分配菜单操作的表。
详见 `docs/RBAC设计文档.md` 第二节。

### 第 4 期 C2 前端：角色管理 + 分配菜单（骨架已建好，2 个文件要填）

**后端补充**：`cmd/system/RoleMenuIdsCmd.java` 已写好完整版（查角色已分配菜单 id，回显勾选用），
不用填，但要跟着一起重新打包（新增了命令）。

**要填的 2 个**：
1. `api/system.js` —— 追加五个函数（listRoles / saveRole / listMenus / queryRoleMenuIds / assignMenu），
   保留 C1 已写的四个
2. `views/system/Role.vue` —— 模板已写好（表格 + 分页 + 编辑弹窗 + 分配权限 el-tree），只填 script setup

**填写顺序**：后端先打包（加了 RoleMenuIdsCmd）→ api/system.js → Role.vue。

**验证清单**：
- admin 登录 → 角色管理页显示角色列表（超管/商户管理员/普通用户等）
- 点"分配权限"给 normal_user(role_id=3) 勾选"商品列表"+"订单列表" → 确定
- 用 newguy（normal_user 角色）**重新登录** → 侧边栏出现商品/订单菜单
- 再打开分配弹窗 → 勾选状态正确回显（queryRoleMenuIds 生效）

**本步关键概念**：el-tree 树形组件、平铺列表转树（parentId）、`nextTick` 等 DOM 渲染、
`setCheckedKeys`/`getCheckedKeys`、权限变更要重新登录（JWT 快照）。

### 第 5 期 D1：商品 + 购物车 + 下单（后端骨架已建好，5 个命令要填）

**已给完整版（不用填）**：
- 实体 4 个：`GoodsSpu`、`TradeCart`、`TradeOrder`、`TradeOrderItem`
- Mapper 4 个：`GoodsSpuMapper`（★ `deductStock` 原子扣库存）、`TradeCartMapper`（findByUser）、
  `TradeOrderMapper`、`TradeOrderItemMapper`

**要填的 5 个命令**（按业务顺序）：
1. `cmd/goods/GoodsListCmd.java` —— 商品分页列表（不按租户隔离，买家看全部商品）
2. `cmd/cart/CartAddCmd.java` —— 加购物车（同商品累加数量）
3. `cmd/cart/CartListCmd.java` —— 查购物车（最薄，一行）
4. `cmd/order/OrderCreateCmd.java` —— ★ 下单：@Transactional 四步（查购物车→算价扣库存→建订单→建明细+清车）
5. `cmd/order/OrderListCmd.java` —— 我的订单列表（按 user_id 隔离）

**验证清单**（curl 或等前端）：
- 商品列表 code 200，返回 3 个商品（手机/平板/耳机）
- 加购手机 2 件 → 购物车有记录
- 下单 → 订单 state=1000 待支付、totalAmount=2000、库存从 5 减到 3
- 购物车清空、订单列表有该订单
- 库存不足时下单失败并回滚（库存不变、无订单）

**本步关键概念**：`@Transactional` 原子性、条件更新 `WHERE stock >= num` 防超卖、
BigDecimal 算钱（不用 double）、订单快照（存商品名价格）、UUID 订单号、UUID 幂等。

### 第 5 期 D2：商品页 + 订单页前端（骨架已建好，3 个文件要填）

**要填的 3 个**：
1. `api/trade.js` —— 五个函数（listGoods / addToCart / listCart / createOrder / listOrders）
2. `views/goods/List.vue` —— 模板已写好（商品卡片 + 数量输入 + 购物车弹窗 + 下单按钮），
   只填 script setup（含 `computed` 算购物车件数/总价）
3. `views/order/List.vue` —— 模板已写好（订单表格 + 状态标签 + 明细弹窗占位），
   只填 script setup（含 `STATE_MAP` 状态映射）

**验证清单**：
- 商品页显示 3 个商品（手机/平板/耳机），带价格库存
- 输入数量 2 点"加入购物车" → 购物车按钮显示件数
- 点购物车 → 看到商品和总价 → 点下单 → 跳订单页
- 订单页显示新订单，状态"待支付"（黄色标签）
- 回商品页刷新 → 库存减少、购物车清空

**本步关键概念**：`computed` 派生值（购物车件数/总价自动重算）、`reactive` 对象当动态 Map
（`quantities[g.id]`）、状态映射表 `STATE_MAP`、弹窗 `el-popover`/`el-dialog`。

### 第 5 期 D3：支付状态机（骨架已建好，4 命令 + 前端按钮）

**已给完整版**：`TradeOrderMapper.transition(id, fromState, toState, userId)` —— 万能条件更新，
用 `WHERE id=? AND state=fromState AND user_id=?` 保证原子性 + 防越权，
返回影响行数（1=成功，0=非法跳转）；用 CASE WHEN 在 toState=2000/3000 时自动设 pay_time/delivered_time。

**要填的 4 个命令**（照 OrderPayCmd 抄，改三个字符串）：
1. `cmd/order/OrderPayCmd.java` —— 1000→2000，serviceCode `order:pay`
2. `cmd/order/OrderDeliverCmd.java` —— 2000→3000，`order:deliver`
3. `cmd/order/OrderFinishCmd.java` —— 3000→4000，`order:finish`
4. `cmd/order/OrderCancelCmd.java` —— 1000→5000，`order:cancel`

**前端 2 处**：`api/trade.js` 加四个函数；`views/order/List.vue` 的 script 末尾加四个按钮处理函数
（模板已改好：不同状态显示不同按钮）。

**验证清单**：
- 订单页对待支付订单点"支付" → 状态变"已支付"，pay_time 有值
- 再点支付（非法跳转）→ 报"订单状态不是待支付"（后端 affected=0）
- 依次发货→完成 → 状态 3000→4000，delivered_time 有值
- 待支付订单点"取消" → 状态 5000
- 多用户场景：用 shopadmin 的 token 操作 admin 的订单 → affected=0 拒绝（防越权）

**本步关键概念**：状态机（显式状态 + 合法转换）、条件更新即乐观锁（防并发重复操作）、
CASE WHEN 收拢副作用、UI 按状态显示操作按钮（前端拦截 + 后端校验双保险）。

### 第 5 期 D4：订单明细接口（骨架已建好，4 处要改）

**已给完整版**：`TradeOrderItemMapper.queryByOrderId(orderId)`（按订单 id 查明细）；
订单页弹窗模板已换成真正的明细表格（商品/单价/数量/小计）。

**要改的 4 处**：
1. `cmd/order/OrderDetailCmd.java` —— 骨架：先查订单校验归属（防越权），再查明细
2. `api/trade.js` —— 加 `orderDetail(id)` 函数
3. `views/order/List.vue` 状态 —— 加 `orderItems` / `detailLoading` 两个 ref，import 加 `orderDetail`
4. `views/order/List.vue` 的 `showItems` —— 改成 async，弹窗打开时查明细

**验证清单**：
- 订单页点"明细" → 弹窗显示商品清单（买了什么、单价、数量、小计）
- 越权测试：拿 admin 订单的 id，用 shopadmin token 调 `order:detail` → 拒绝

**本步关键概念**：越权防护模式"先校验归属再操作资源"——
任何按 id 操作的接口（明细/删除/支付）都要先确认资源属于当前用户。

### 第 6 期 D1：Lua 原子预减库存（骨架已建好，4 处要填）

**已给完整版**：秒杀活动表 `seckill_activity`（手机秒杀价 199、库存 100）、
`SeckillActivity` 实体 + Mapper、put 好了测试数据。

**要填的 4 处**：
1. `resources/seckill.lua` —— 三段逻辑：① SISMEMBER 幂等检查 ② GET 库存检查
   ③ DECR + SADD 原子扣减，返回 1/0/-1
2. `service/SeckillService.java` —— ① `@PostConstruct` 加载脚本到 `DefaultRedisScript<Long>`
   ② `warmUp` 预热库存到 Redis ③ `trySeckill` 用 `redisTemplate.execute(script, keys, args)`
3. `cmd/seckill/SeckillWarmUpCmd.java` —— 调 warmUp
4. `cmd/seckill/SeckillCmd.java` —— 调 Lua 预减 → 按返回码分支 → 建订单（seckillKey 幂等）

**验证清单**（关键：并发压测）：
- 先调 `seckill:warmUp?spuId=1` 预热 100 件到 Redis
- 单次抢购 `seckill:do?spuId=1` → 返回订单（seckillKey=1_1，总价 199）
- 重复抢同一用户 → "您已参与过秒杀"
- **并发压测**：100 库存、200 个不同用户并发抢 → 恰好 100 单成功、100 单"已抢完"
  （用 shell 脚本 `seq 1 200 | xargs -P 50 -I{} curl ...` 模拟）
- 查库确认订单数 = 100，Redis 库存 = 0

**本步关键概念**：Redis 单线程原子执行 Lua（"检查+扣减"临界区）、
KEYS/ARGV 分离（集群 slot 要求）、`@PostConstruct` 预加载脚本、
双层幂等（Redis SADD + MySQL 唯一键）。

### 第 6 期 D2：令牌桶限流（骨架已建好，2 处要填）

**已给完整版**：SeckillCmd 已接入限流（构造器注入 RateLimitService + doCmd 开头判断），
限流不通过抛“手慢了，请稍后再试”。capacity=10、rate=2/秒（压测参数）。

**要填的 2 处**：
1. `resources/ratelimit.lua` —— 令牌桶逻辑：① HGET tokens/ts 初始化 ② 算时间差补令牌
   （`math.min(cap, tokens + elapsed*rate)`）③ tokens>=1 则扣减写回 return 1，否则 return 0
2. `service/RateLimitService.java` —— ① `@PostConstruct` 加载脚本 ② `tryAcquire(key,capacity,rate)`
   用 `System.currentTimeMillis()` 作 ARGV[3]

**验证清单**：
- 单次抢购正常放行（桶里有令牌）
- 并发压测 200 请求（限流 rate=2/秒）→ 大部分被"手慢了"拒绝，放行≤10 个
- 等几秒再抢 → 桶补充了令牌，又能放行
- Redis `HGETALL rate:seckill:1` 看 tokens/ts 变化

**本步关键概念**：令牌桶vs固定窗口（容忍突发）、时间戳由Java传入（脚本确定性要求）、
`math.min` 封顶防令牌无限累积、限流放在最外层（挡在 Redis 库存之前）。

### 第 6 期 D3：MQ 异步落库（已完成）

用 **Redis Stream** 替代同步建单（复用已有依赖，不需装 RabbitMQ）：
`seckill:do` 限流 → Lua 预减 → XADD 消息，立即返回 `{status:QUEUED, orderNo, messageId}`；
消费端 `SeckillOrderConsumer` 异步建单，手动 ACK + `seckill_key` 双重幂等。
XADD 失败时用 `seckill_compensate.lua` 原子回补库存和幂等集合，防少卖。

**压测**（屏蔽限流干扰）：
```bash
java -jar backend/target/mall-pro-learn-backend-0.0.1.jar --server.port=8089 \
  --mall.seckill.rate.capacity=1000 --mall.seckill.rate.per-second=1000.0
python backend/seckill_stress_test.py
```
脚本自校验 7 项：请求数守恒 / 不超卖 / 不少卖（预减数=订单数）/ 幂等集合一致 /
订单无重复 / Pending 清零 / 订单字段正确。实测 200 请求 0.72 秒，100 成功 100 抢完。

**关键概念**：MQ 削峰、消费组与 ACK、手动 ACK 防丢消息、双层幂等、双写不一致的边界。

### 第 6 期 D4：对账补偿（已完成）

- `GET /app/seckill:reconcile[?spuId=1]` —— 看差异清单（少卖/多卖/库存账不平/超卖）
- `GET /app/seckill:compensate` —— 补建少卖订单 + XCLAIM 认领 Pending 重放，返回 `{fixed:n}`
- 两个定时任务默认 60 秒对账、120 秒补偿，参数在 `application.yml` 的 `mall.seckill.reconcile/compensate`；
  补偿单轮有 30 秒时间预算（`max-duration-ms`），到点就停，剩余差异下一轮再修（补单幂等，重跑安全）；
  单笔补单 5 秒整体超时 + 单条 SQL 3 秒语句超时（`orTimeout` + Mapper 的 `@Options(timeout = 3)`），
  超时本地重试 2 次再放弃，抛异常让消费端重试——不会把"不确定建没建成"当成成功。
  补单跑在独立线程池（4~8 线程 / 队列 100），连续失败 3 次触发熔断（冷却 10 秒后半开试探），
  防止数据库整体变慢时雪崩。完整设计见 `docs/超时机制设计说明.md`

三个不变量：`stock + 已抢人数 == totalStock`、`已抢人数 == 订单数`、`订单数 <= totalStock`。
故障注入实测：删掉一笔订单后 4 秒内自动补回，再触发补偿返回 `fixed=0`。

### 第 6 期 D5：秒杀前端页（已完成）

`api/seckill.js` 封装活动查询/预热/抢购/对账；`views/seckill/Config.vue` 展示倒计时、
秒杀价、剩余库存、参与状态，按状态切换抢购按钮。登录 admin/shopadmin 后访问
http://localhost:5174/seckill/config 抢购（库存还没预热时先点"预热库存"）。

**关键概念**：computed 派生状态、setInterval 倒计时、后端一次给齐"能不能抢"的判断依据。

### 平台 admin · 租户管理（已完成）

三端体系的 admin 端：`tenant:list/create/update/enable/disable` 五个命令 +
`views/system/Tenant.vue` 页面（菜单在"系统管理 → 租户管理"）。
**只有 tenant_id=0 且带 super_admin 角色能操作**——后端 `@MiniCmd(permission)` 和
`BaseCmd.requirePlatformAdmin()` 双重把关，商户管理员即使被误授权也进不来。

- 编码 `tenant_code` 只允许小写字母/数字/短横线，全局唯一；逻辑删除的行仍占唯一键，
  查重用 `findAnyByCode`（含 deleted）
- 停用只改 status，不做物理删除（租户下有用户/商品/订单，删了留孤儿数据）；
  禁止停用 id=0 的运营平台自身
- 已初始化的库执行 `backend/src/main/resources/db/migration/tenant-admin.sql` 补菜单和授权
- 完整设计（M1 检查表、命令契约、踩坑、验收）见 `docs/租户管理开发文档.md`

### 审计日志查询（已完成）

`audit:list` 命令 + `views/system/Audit.vue`，仅平台超管可查：
按命令名/操作人/成功失败/日期范围筛选，库里已有 1000+ 条日志。
**顺手堵了个安全洞**：原来登录密码明文写进了 `sys_audit_log.params`
（库里实测有 `password=secret123`），现在 `AppController.maskParams()` 在发布事件前按 key 打码，
历史明文由 `db/migration/audit-query.sql` 清理。已初始化的库执行这个迁移脚本补菜单和授权。

### C 端 · 收货地址（已完成，含下单联动）

业主收货地址 `address:add/list/detail/update/delete/setDefault` 六个命令 +
`views/mall/Address.vue` 页面（路由 `/mall/address`，PC 导航和手机 TabBar 都有入口）。
`member_address.user_id` 指向 **member_user.id**——两套 ID 空间都从 1 开始，
所以 `BaseCmd.requireMember()` 把后台 admin token 挡在门外；业主之间的水平越权
由 `findOwned()` 统一报"地址不存在"。默认地址唯一靠事务内"先清后设"，
表上不建唯一约束（业务允许 0 条默认）。存量库执行
`backend/src/main/resources/db/migration/member-address.sql` 建表。

**下单联动**：Checkout 选地址 → `order:create` 可选 `addressId`（校验归属，
不是自己的 404）→ trade_order 落 `receiver/phone/address_detail` **快照**
（地址以后改删不影响历史订单，与订单明细存价格快照同理）；
买家订单明细和后台订单明细都展示收货信息，发货照快照寄。
秒杀单 / 不传地址的老流程完全兼容。存量库再执行
`db/migration/order-address.sql` 补 trade_order 的 4 列。

**发货前可改地址**：`order:updateAddress`（仅业主）——订单在 1000/2000 状态
可换收货地址或给没挂地址的老订单补一个；快照四字段整体替换；
UPDATE 的 WHERE 带 `state IN ('1000','2000')` 防发货竞态。
完整变更说明见 `docs/收货地址变更说明.md`。

### 租户停用禁登录（已完成）

`tenant:disable` 过去只改 `sys_tenant.status`，停用后账号照样登录下单。
现在 `service/TenantAccessGuard` 把闸门收口到三处：`member.login`（C 端业主）、
`auth.login`（后台账号）、`JwtAuthFilter`（已签发的旧 token——JWT 无状态，
不拦会一直有效到过期）。平台 `tenant_id=0` 豁免：`sys_tenant` 里 platform 行
`status=0` 是「不是商户、不参与启停」的语义，且命令硬禁止停用 id=0。
请求闸门带 5 秒缓存，停用/启用命令主动 `invalidate()` 保证即时生效；
租户页停用前有二次确认提示后果。`member.register` 原本就校验租户状态，一并纳入门禁。
回归：`TenantDisableLoginTest` 4 用例 + HTTP 冒烟 9 项。

### 第 8 期：买家端响应式页面（骨架已建好，7 个文件要填）

**形态决策**：一套 Vue 应用 + 两套 Layout——`/mall/*` 走 MallLayout（顶部导航 + 手机底部 TabBar），
现有后台路径原样不动。CSS 响应式适配手机和 PC，不引入 Vant、不拆独立应用。

**已给完整版**：`layout/MallLayout.vue`（机械劳动）、路由 `/mall/*` 六条（router/index.js 已改）。

**要填的 7 个**：
1. `api/mall.js` —— 9 个已有接口函数 + 3 个缺口函数（goods:detail / cart:remove / cart:update，
   缺口先注释，等后端补）
2. `views/mall/Home.vue` —— 商品卡片网格（手机 2 列 / PC 4 列）+ 加购 + 分页
3. `views/mall/Detail.vue` —— 商品详情（临时从列表找，等 goods:detail）
4. `views/mall/Cart.vue` —— 购物车（合计 computed，删除按钮先禁用）
5. `views/mall/Checkout.vue` —— 确认下单
6. `views/mall/Orders.vue` —— 我的订单 + 支付 + 明细弹窗
7. `views/mall/Seckill.vue` —— 买家秒杀页（倒计时复制 Config.vue）

**后端要补的 3 个缺口**：`goods:detail`、`cart:remove`、`cart:update`——做页面时自然暴露的，
按"骨架 → 填 → 验证"循环补。

**验证清单**：
- 浏览器打开 `/mall/home` → 商品列表；手机尺寸（缩窗口）→ 底部 TabBar 出现
- 首页加购 → 购物车查看 → 去结算 → 下单 → 我的订单 → 支付
- `/mall/seckill` 抢购 → QUEUED → 订单页看到待支付订单
- 后台路径（`/dashboard`、`/system/user`）不受影响

**本步关键概念**：`@click.stop` 阻止事件冒泡、响应式 CSS media query、
一套应用两套 Layout、路由嵌套、`route.params.id` 取路径参数。

## 怎么练（建议）

1. 打开一个 TODO 文件，先读注释里的“提示”，理解要写什么。
2. **自己敲**，不要直接复制原项目的代码。卡住超过 10 分钟再看参考答案的对应文件。
3. 每步跑通后，对着 `docs/` 里的说明理解“为什么这么写”，再进下一步。
4. 遇到报错把截图发我，我帮你定位——但先自己看一遍异常信息。

## 常用命令备忘

**PowerShell 专用：**
```powershell
mvn.cmd -f backend/pom.xml -q -DskipTests package
# 启动用 PowerShell 时直接带 -D 覆盖端口，不需要 env -u
java -jar backend/target/mall-pro-learn-backend-0.0.1.jar -Dserver.port=8089
```

**Git Bash 专用：**
```bash
# 清 SERVER__PORT 防环境变量覆盖端口
env -u SERVER__PORT java -jar backend/target/mall-pro-learn-backend-0.0.1.jar --server.port=8089

# 前端安装依赖和启动（清 NODE_OPTIONS 钩子，缓存指到项目内）
NODE_OPTIONS= npm install --cache ./.npm-cache
NODE_OPTIONS= npx vite --host 0.0.0.0

# Redis（Windows 服务方式起不来，直接跑 exe）
"D:/radis/Redis-8.10.0-Windows-x64-cygwin-with-Service/redis-server.exe" --daemonize no --port 6379
```
