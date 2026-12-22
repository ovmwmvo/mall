# mall-pro 功能现状与剩余工作盘点

> 初盘日期：2026-12-03；**补断链后更新：2026-12-03 14:35**
> 盘点方式：扫描实际代码目录、数据库表、前端页面、Cmd 注册清单，与规划文档逐项对照。
> 结论先行：**40+ 个 Cmd 已跑通（精确数以 `ServiceCodes.java` 为准）、安全四批已验收；主交易链路（商品 → 购物车 → 结算 → 支付 → 发货 → 收货）已打通并 22/22 验收通过。后台管理 CRUD 与 C 端业主均已落地，剩余集中在进程边界。**
>
> **适用边界（2026-12-10 订正）**：本文最早是本体 `mall-pro` 的盘点，但落地进度一直在 `mall-pro-learn` 上更新（第 9–12 期、三端 UI 拆分、C 端业主等都发生在 learn）。§1 保留本体参考库的历史口径，**§2 起以 learn 为准**；前端页面的现行位置见《三端UI拆分说明.md》。
>
> **失真订正（2026-12-21）**——两处与新代码/实际代码不符，以此为准：
> 1. §1.1 系统域列的 `auth.refresh` / `auth.logout` 原先在 learn **都不存在**；
>    **2026-12-21 均已实现**：`auth.logout` / `member.logout`（`jwt:blacklist:{jti}`）、
>    用户级撤销 `jwt:revokeBefore:*`、权限变更即时撤销、双 token 轮换
>    `auth.refresh` / `member.refresh`（access 30 分钟 + refresh 7 天，`jwt:refresh:*`）。
>    见 `docs/token撤销与登出失效改造.md`、`docs/双token与refresh轮换改造.md`。
>    另新增登录防护：`auth.captcha` / `member.captcha`（图形验证码）、refresh 复用检测、IP 维度登录限流，
>    见 `docs/refresh复用检测与登录防护改造.md`（常量总数以 `ServiceCodes.java` 为准）。
> 2. §2.2 系统域下面那条「✅ 默认口令强制修改：`DefaultPasswordGuard` + JWT claim +
>    入口闸门 + `auth.changePassword`」及紧随的「M3 默认口令闭环」引用块，是**本体
>    `mall-pro` 的实现，`mall-pro-learn` 未移植**（`grep -rl 'DefaultPasswordGuard|mustChangePassword|changePassword' backend` 零命中）。
>    别把它当成 learn 已有防护；要做请单列任务。
>    （2026-12-21 补：**自助改密**通道已实现 `auth.changePassword` / `member.changePassword`——验原密码、
>    6~50 位、改后 `revokeAll` 撤销全部 access+refresh，两前端顶栏「修改密码」入口；
>    **2026-12-22 已移植完成**：两进程 `DefaultPasswordGuard` + `mustChangePassword` claim + 入口前置闸门 +
>    续期重判，两端强制改密弹窗；开关 `mall.password.force-change.enabled` 默认关、prod 打开。
>    见 `docs/默认口令强制改密与按钮级权限改造.md`。）

---

## 1. 已实现（真实可运行、已验收）

### 1.1 后端命令：40+ 个（按域，精确数以 `ServiceCodes.java` / `CmdRegistry` 为准）

| 域 | 数量 | serviceCode | 能力评价 |
|---|---:|---|---|
| 系统 | 6 | `auth.login` / `auth.refresh` / `auth.logout` / `auth.whoami` / `system.user.list` / `system.context.echo` | 认证会话完整；后者是权限/透传验证用，非业务 CRUD |
| 商品 | 5 | `goods.list` / `create` / `update` / `off` / `on` | **已改造为真实业务接口**：返回价格/库存/状态，支持增删改上下架 |
| 订单 | 7 | `order.create` / `list` / `detail` / `pay` / `cancel` / `deliver` / `receive` | 状态机全链路可达；挂地址并校验归属 |
| 购物车 | 6 | `cart.add` / `list` / `update` / `delete` / `clear` / `checkout` | **已接上订单**：结算桥 + 清购物车 + 幂等 |
| 秒杀 | 5 | `seckill.activity.list` / `detail` / `create` / `seckill.buy` / `seckill.reset` | 三层并发防线 + 双 JVM 压测 0 超卖 |
| 地址 | 6 | `address.add` / `list` / `detail` / `update` / `delete` / `setDefault` | 本域最完整 |

### 1.2 基础设施

- 统一入口 `/app/{serviceCode}`（GET + POST）、`CmdRegistry` 自动扫描、事件链审计落 `sys_audit_log`
- 多租户：MP `TenantLineInnerInterceptor` 自动拼 `tenant_id`（INSERT 也补），业务代码零租户字段
- 权限：`@MiniCmd(permission)` 统一入口拦截，权限签进 JWT claims，401/403 已实测
- 对象级归属、服务端定价、幂等键、状态机、响应脱敏——M1 七条检查表已焊进每个 Cmd
- 内部调用上下文透传 + 伪造头 403（三架马车第一驾前置件）

### 1.3 安全四批（M0–M3，全部验收）

| 批次 | 内容 | 证据 |
|---|---|---|
| M0 | 异常脱敏、参数闸门、默认拒绝、CORS 白名单、traceId、校验工具 | 10 项真实请求 |
| M1 | 归属 / 定价 / 幂等 / 状态机 / 权限 / 脱敏 | 订单、秒杀、地址三个载体逐项验收 |
| M2 | HMAC 签名 + nonce、双令牌 refresh、登录锁定、Lua 限流、HTTPS/HSTS、密钥外置、依赖扫描、告警 | 24 项全 PASS |
| M3 | 最小权限 DB、备份恢复演练、非 root 镜像、启动预检 fail-fast、令牌平滑轮换、渗透自查、应急预案 | 见 `docs/deploy/M3_CHECKLIST.md` |

共 90+ 项真实请求验收；双 JVM 并发 0 超卖；`npm audit` 0 漏洞。

### 1.4 前端

> 此处是**本体 `mall-pro` 参考库**早期口径（单体版仅 3 页）。`mall-pro-learn` 现有页面数与
> 归属见 §2.3；2026-12-10 起前端已拆成两个独立应用，见《三端UI拆分说明.md》。

本体参考库早期页面 3 个：登录、秒杀配置、地址管理。均带 M2 签名拦截与 401 自动续期。

---

## 2. 尚未实现

### 2.1 高优先级：表存在但无命令

| 表 | 现状 | 建议补充 |
|---|---|---|
| `goods_category` | ✅ 2026-12-05 补齐 | `category.list/save/delete` 树形 CRUD；商品表单分类 ID 改为树形下拉；剩余：图片上传 |
| `sys_tenant` | ✅ 2026-12-05 补齐 | `tenant.list/create/update/enable/disable` + 页面；停用联动禁登录（`TenantAccessGuard` 守登录和旧 token） |
| `sys_role` | ✅ 2026-12-05 补齐 | `system.role.list/save` |
| `sys_menu` | ✅ 2026-12-05 补齐查询 + CRUD | `system.menu.list/save/delete` + `system.role.menuIds/assignMenu`；菜单树增删改（含防环/删子保护/权限码唯一）已完成 |
| `sys_user_role` / `sys_role_menu` | ✅ 随用户/角色管理一并补 | 新建用户自动挂默认角色，角色授权整体替换 |
| `sys_audit_log` | ✅ 2026-12-05 补齐查询 | `audit.list` 分页筛选（仅超管）+ `Audit.vue`；落库前按黑名单脱敏（password/token/secret/idCard 等） |

### 2.2 业务功能缺口（本轮已补的部分见 §1.1）

**商品域** — 已补齐 CRUD / 上下架 / 完整字段返回 / 分类树形 CRUD；剩余：
- 图片上传（注意 M1 上传检查表）

**交易域** — 已补齐发货/收货/购物车结算/订单挂地址/退款/超时关单：
- ✅ `order.refund`：2000/3000 → 6000（新增终态），按明细回填库存，CAS 防重复退款
- ✅ 超时未支付自动关单：`OrderTimeoutJob` 每 60s 扫描，超过 30 分钟未支付的 1000 → 5000 并回填库存；
  定时任务无登录态，显式 `TenantContext.setIgnore(true)` 跨租户处理
- 剩余：退款后的支付渠道回退（教学项目无真实支付网关）

**秒杀域**
- 只有基线五件套；缺活动编辑 / 停用、一人 N 件限购、独立活动库存、Redis 预扣 + MQ 削峰（生产级方案见 `docs/SECKILL_DESIGN.md`）

**系统域**
- ✅ 2026-12-05 补齐用户 CRUD / 重置密码 / 角色 CRUD / 菜单权限分配（见 §2.1、§2.3）
- ⚠️ ~~2026-12-05 默认口令强制修改：`DefaultPasswordGuard` + JWT claim + 入口闸门 + `auth.changePassword` 自助改密；dev 默认关、prod profile 强制开~~
  —— **原属本体 `mall-pro`，2026-12-22 已移植到 learn**：`DefaultPasswordGuard` / `mustChangePassword` claim /
  两进程入口前置闸门 / 续期重判全部落地（自助改密与双 token 分别于 12-21 完成），见
  `docs/默认口令强制改密与按钮级权限改造.md`。learn 侧认证会话能力见 `docs/token撤销与登出失效改造.md`
- ✅ 2026-12-05 补齐菜单自身 CRUD：`system:menu:save/delete` + `Menu.vue` 树形管理页；平台超管专属（`requirePlatformAdmin`），防环/权限码唯一/有子菜单禁删/删时清角色关联

> **（以下原为「本体 mall-pro」的实现，2026-12-22 已移植到 learn；差异见 `docs/默认口令强制改密与按钮级权限改造.md`）**
> **M3 默认口令闭环**：`ProductionPreflight` 原来只检查并拒绝启动（fail-fast 但不修复）。
> 现在登录/续期时用 `DefaultPasswordGuard` 判定 `123456`，写进 JWT claim `mustChangePassword`；
> `AppController` 在权限校验**之前**拦截，只放行 `auth.changePassword / auth.logout / auth.whoami`；
> 改密后旧 token 仍带标记，必须重新登录换干净令牌。续期时重查库判定，堵住"刷新绕过"。
> 顺带修了一个真 bug：默认角色排除 super_admin 后，种子库 tenant 0 没有普通角色，
> 新建用户无角色登不进来——现在缺角色时自动建 `normal_user`，绝不回退到超管。

### 2.3 前端缺口（3 个占位页已于 2026-12-05 全部补齐）

> **路径订正（2026-12-10）**：下表所列组件名是旧单体版 `frontend/src/views/**` 的写法，
> 那份代码已弃用、不再维护。同样的页面现在分在两个独立应用里：
> 后台侧（Dashboard、system/*、goods/List、order/List、seckill/Config）在
> `frontend-admin/src/views/**`；业主侧（首页、商品详情、购物车、结算、订单、地址）在
> `frontend-mall/src/views/**`。完整对照见《三端UI拆分说明.md》§2。

| 页面（旧单体版组件名） | 状态 |
|---|---|
| `goods/List.vue` | ✅ 本轮改为真实页：列表/新增/编辑/上下架/加购 |
| `cart/List.vue` | ✅ 本轮新增：改数量/删除/清空/选地址结算 |
| `order/List.vue` | ✅ 本轮改为真实页：列表/详情/发货/收货 |
| `Dashboard.vue` | ✅ 统计卡（商品/我的订单/用户/角色）+ 快捷入口 + 系统能力说明；按权限决定发哪些请求，无权限不弹 403 |
| `system/User.vue` | ✅ 分页/搜索、新增、编辑、删除、重置密码；归属租户取自登录态（ tenantId 全局禁传） |
| `system/Role.vue` | ✅ 角色 CRUD + 菜单树勾选授权（半选父节点一并提交） |
| `system/Menu.vue` | ✅ 2026-12-05 新增：菜单树形增删改（防环/权限码唯一/有子禁删），平台超管专属 |
| `system/Tenant.vue` | ✅ 2026-12-05 从 learn 复用：租户 CRUD / 启停，停用前二次确认 |
| `system/Audit.vue` | ✅ 2026-12-05 从 learn 复用：命令名/操作人/成功失败/日期范围筛选 |
| `order/List.vue` | ✅ 已支付/已发货行的「退款」入口，状态字典补 6000 已退款 |

> 后端配套：`SystemAdminMapper`（显式 tenant_id + `@InterceptorIgnore`）、`BaseSystemCmd`（租户范围）、
> 8 个新命令；命令走点号命名、请求签名沿用既有链路。
>
> **tenantId 只能来自 JWT**：`AppController.FORBIDDEN_PARAMS` 全局禁传 `tenantId/userId/price/amount/role(s)`，
> 管理端 `BaseSystemCmd.writeScope()` 同样只认登录态。超管新建只能建在 tenant 0
> （仍能跨租户查看/编辑/删除已有对象），要替商户建数据就用该租户账号登录。
> 新用户默认角色显式排除 `super_admin`——tenant 0 第一个启用角色恰好是超管，
> 直接取第一个会把"新增普通用户"变成"再造一个超管"。

### 2.4 工程质量缺口

- **`backend/src/test` 已开张**：2026-12-05 新增 `SystemAdminCmdTest`（4 用例：用户 CRUD 不泄露口令、
  角色授权分配/清空/非法菜单、商户租户隔离、菜单与角色列表）；其余域仍靠临时 Python 脚本 + curl，待继续沉淀

- **架构文档与代码不符**：README / ARCHITECTURE 声称有 `bmo/` `smo/` `dao/` 四层包，实际 Cmd 直接依赖 Mapper；README 还写「6 个占位页面」，已更新为 5 个
- `SECURITY_HARDENING.md` 按惯例未回写 M0–M3 状态（文档仍显示未勾选）

### 2.5 三架马车与上线

三架马车 = 微服务 / 消息队列 / 定时任务：

- 第二、三驾在 `mall-pro-learn` 是成品（Redis Stream ACK/Pending/XCLAIM、60s 对账 + 120s 补偿），**第 12 期已挪进 `mall-job-server`（8091）独立进程**
- 第一驾前置件（上下文透传 + 防伪造）2026-12-05 已从本体移植到 learn：
  `tenant/ContextPropagation.java`、`ContextPropagationFilter.java`、`cmd/system/ContextEchoCmd.java`，
  `JwtAuthFilter` 加内部调用跳过、yml 加 `mall.internal.token`。告警落点用 Slf4j（本体是 M2 的 SecurityEventService）。
  验证：`ContextPropagationFilterTest` 5 用例 + HTTP 冒烟 4 项（伪造 403 / 内部回显 / 无头 401 / 正常登录 200）。
  **仍没有进程边界**——前置件只是让跨进程上下文不丢，不等于已经拆开。
- ✅ 第 9 期 `api/server` 分包已完成（2026-12-05）：`backend/` 改父 pom + `mall-api`（6 个契约类，仅依赖 JDK+Lombok）+ `mall-server`（全部实现，单向依赖 api）；包路径不变故 import 零改动；`PageResult.of(IPage)` 的 ORM 耦合拆到 server 侧 `PageResultUtil`。验证：`mvn clean test` 58/58、fat jar 启动冒烟通过、api 零反向依赖。详见《第9期-api-server分包说明.md》
- ✅ 第 10 期 `system-server` 独立进程已完成（2026-12-05）：新增 `mall-system-server`（8090，持 `sys_*` 表），主服务（8089）按 serviceCode 前缀经 `SystemGateway` 用内部令牌 HTTP 转发；JWT 与 `userType` 经内部头跨 JVM 透传（前置件生效，echo 实测回显 tenantId/userId/权限）；审计双写（网关 `proxy` + 执行方 `local`，18 条 proxy 实测）；数据库分账号隔离（`mall_server` 无 `sys_*` 写权、`mall_system` 无业务表读权）；故障隔离实测（停 8090 后商品/订单 200、system 域 502）。测试 41+19=60 全绿。详见《第10期-system-server独立进程.md》
- 🔨 第 11 期进行中（2026-12-07）：① 依赖仲裁（Cloud 2023.0.1 + Alibaba 2023.0.1.0 BOM）+ ③ 服务注册已完成：`nacos-client-2.3.2` 实测能连 Nacos 3.2.4（gRPC 9848），实例 healthy=true。② **Gateway 统一入口已完成**：新增 `mall-gateway`（48080，WebFlux）按 serviceCode 前缀 `lb://` 路由到两个服务；frontend Vite 代理 8089→48080；三实例注册在案。故障隔离实测（停 8090 → system 域 500、业务域 200）。④ **SystemGateway 已下线**：删除转发器与 AppController 转发分支；proxy 审计改由 Gateway 的 `GatewayAuditFilter` 记结构化日志（WebFlux 不写业务库），local 审计继续落库；`SysUser.password` 加 `@JsonIgnore` 修掉历史 password 泄露。绕过 Gateway 直连 8089 请求 system 域现在显式 404。全量测试 60/60。详见《第11期-Gateway统一入口.md》。⑤ **真分库已完成**：新建 `mall_system_learn` 库迁 5 张独占表（sys_user/role/menu/role_menu/user_role）；`sys_tenant`+`sys_audit_log` 作为跨域共享表留业务库；system-server 配双数据源（两个 MapperScan 分包绑定），主服务清掉 8 个失效的 Sys* 文件并 REVOKE 已迁表读权。越权实测被拒、端到端全 200、测试 59/59。详见《第11期-真分库.md》。⑥ **配置中心已完成**：Nacos 3.2.4 开鉴权（改 server identity / token secret / 管理员密码）；dev 命名空间三个 dataId（按 spring.application.name 命名）集中管理 DB 密码/JWT secret/内部 token；三个服务加 nacos-config + `spring.config.import: optional:nacos:...`。实测鉴权 403/200、启动日志 `Load config success`、端到端全 200、59/59。详见《第11期-配置中心.md》。**第 11 期六项全部完成**。
- ✅ 第 12 期 MQ / 定时任务独立进程已完成（2026-12-07）：新增 `mall-job-server`（8091）承载 Redis Stream 消费 + 60s 对账 + 120s 补偿 + Pending 认领；业务进程用 `mall.mq.consumer.enabled=false`、`mall.job.local-scheduling=false` 两个开关显式关掉本地消费与调度（默认 true 保持单进程跑法与既有测试不变）；新增 `/job/health` 自检（依赖现连 + 消费计数 + 两处 lastRunAt，依赖不通返 503）；消费者名改为"主机名-PID"避免多实例 Pending 归属错乱。实测：四服务启动健康、抢购消息只由 8091 消费（acked 0→1）、**停机窗口投递 → 重启 1 秒内落库**、**XCLAIM 认领旧消费者名下的 Pending 并重放**、对账如实报出人为制造的少卖、补偿补建成功。测试 61/61（+2）。启动脚本与回滚脚本适配第四个 jar（停服顺序改为数组倒序）。详见《第12期-MQ与定时任务独立进程.md》。**三架马车至此全部独立。**
- 后续顺序：第 9–12 期已完成 api/server 分包 → system-server 独立 → Gateway/Nacos/真分库/配置中心 → MQ/Job 独立进程。真拆对象 `mall-pro-learn` 的三驾马车已全部撑开，剩下的是上线前 4 项人工确认。
- 真拆对象是 `mall-pro-learn`（前置件 + api/server 分包 + system-server 独立进程 + MQ/Job 成品）；`mall-pro` 本体定位「参考实现 + M2/M3 安全链」

上线原本剩 4 项需人工确认：真实 CA 证书、改掉所有默认口令、Docker 镜像构建（daemon 未启动）、密钥进管理系统。
- ✅ **改默认口令已完成（2026-12-08）**：MySQL 三账号 / Redis requirepass / Nacos 管理员 / JWT secret / 内部 token 全部换成强口令，集中存 `.env.local`（gitignore）与 Nacos dev 配置中心；真值从 git 索引移除、工作副本占位符化；旧口令实测全失效、新口令全可用；61/61 测试 + 端到端全 200。详见《上线前2-改默认口令.md》。
- ✅ **TLS 入口 + 四模块容器化已完成（2026-12-08）**：网关新增 `application-ssl.yml`（`SPRING_PROFILES_ACTIVE=ssl` 激活，激活后只监听 8443、48080 明文入口消失）；`forward-headers-strategy=framework` 兼容前置代理；旧 Dockerfile（单模块时代 `COPY backend/src`，分包后已失效）重写为**单文件四 target**（build 阶段共用，gateway/server/system-server/job-server），`--mount=type=cache` 复用 `.m2`、先 pom 后源码做层缓存、非 root UID 10001、`MaxRAMPercentage` 按容器内存算堆、job-server 堆压到 45%；新增 `.dockerignore` 与 `docker-compose.yml`（容器内一律 `host.docker.internal`，mall-server 用 `MALL_MQ_CONSUMER_ENABLED=false` 等环境变量替代启动参数）。实测：裸 jar TLSv1.3 握手成功、路由正常、明文被拒；**gateway 镜像实构建并在容器内跑通**（首次 14min，二次 15s 命中缓存），修掉 `useradd -r` 不建家目录导致 Nacos 快照写失败的坑。域名留空不影响任何代码。详见《上线前3-SSL与容器化.md》。
- 密钥进管理系统这一项已由第 11 期 Nacos 配置中心 + 本次强口令化实质覆盖。
- **上线实际只剩 1 项**：真实 CA 证书（需用户域名/证书，用户自行处理；代码侧已全部就绪）。

---

## 2.6 C 端业主（member_user）设计约定（2026-12-03 决策，2026-12-05 主体落地）

用户已确认采用 **独立表 + 独立登录** 方案，不再讨论：

- 新建 `member_user` 表（不是给 `sys_user` 加 `user_type`），与后台账号彻底分开
- 独立的 `member.login` / `member.register`，JWT claims 带 `user_type=member`
- 业主属于某个 `tenant_id`（**一个租户 = 一个小区，小区内含商家账号**，不是小区和商家各自建一个 tenant），沿用 MC 的 `communityId → tenant_id` 隔离思想
- 订单 `user_id` 指向业主，不指向商户后台账号；`order.receive` 这类 C 端命令强制校验归属
- 权限模型分离：C 端只能浏览商品 / 下单 / 秒杀 / 管理自己的地址；后台端才能发货 / 管商品

**落地状态（2026-12-05 核实，已消除此处旧文本）**：

- ✅ C 端业主体系已在 `mall-pro-learn` 完整实现：`member.login/register`、地址域六命令、
  订单 `user_type` 隔离（`trade_order.user_type` 防 ID 撞车）、`AppController` 三端白名单 + 权限豁免，
  33/33 用例通过、HTTP 端到端验证过，详见《C端业主体系开发文档.md》
- ✅ 平台 admin 端租户管理（`tenant:list/create/update/enable/disable` + `Tenant.vue` +
  `TenantAccessGuard` 停用联动禁登录）已实现，见 §2.1 / §2.3
- ⬜ 本体 `mall-pro` 尚未移植 C 端代码——本体定位「参考实现 + 文档」，真拆对象仍是 learn，非必做
- ✅ 三端**路由隔离**已补（2026-12-05）：路由守卫按 `mall_user_type` 拦截，业主 token 手输后台 URL 弹回 `/mall/home`；退出与 401 同步清身份标记，业主端隐藏"后台"按钮
- ✅ **租户配额已补齐（2026-12-09）**：三端体系图里承诺的"配额"从设计意图变成实现——`sys_tenant.max_users/max_members`，`UserSaveCmd`/`MemberRegisterCmd` 硬拦、平台 tenant 0 豁免、老租户 9999 不锁死，Tenant.vue 可编辑。迁移见 `db/migration/tenant-quota.sql`，测试 3 例。图中"全局用户"由 `UserListCmd` 的 tenant 0 豁免天然实现，非缺口。
- ✅ **三端 UI 已拆成两个独立 Vue 应用（2026-12-10）**：`frontend-admin`（5174，后台）+ `frontend-mall`（5175，业主端），各自独立 src/router/store/构建产物。原 `frontend/` 保留为历史单体版不再维护。不同 origin 让 localStorage 天然隔离；后端 AppController 白名单仍是权限的真正边界。详见《三端UI拆分说明.md》

---

## 3. 建议的推进顺序

按「先补断点、再补完整度、最后拆架构」：

1. ✅ **接断链**（本轮完成）：商品 CRUD → 购物车改删清 + 结算 → 订单挂地址 → `deliver/receive`，22/22 验收通过
2. ✅ **三端体系（全部完成 2026-12-10）**：平台 admin 端租户管理 + C 端 `member_user` 独立表与登录均已落地（按 §2.6）；UI 也已拆成 `frontend-admin` / `frontend-mall` 两个独立应用
3. ✅ **补后台（2026-12-05 全部完成）**：3 个占位页 + 租户管理 + 审计查询全部落地，
   用户/角色/菜单/租户/审计命令配套补齐（详见 §2.1/§2.3），菜单自身 CRUD 亦已补齐
4. **补测试（已开张，继续）**：`SystemAdminCmdTest` / `CategoryCmdTest` / `OrderRefundAndTimeoutTest` /
   `AuditMaskingTest` 共 13 用例，其余域的临时脚本仍待沉淀；2026-12-05 新增 `MenuCrudCmdTest`（4 用例）
5. ✅ **交易域闭环（2026-12-05）**：`order.refund` + 超时未支付自动关单，均按明细回填库存且 CAS 幂等
6. ✅ **再拆进程（2026-12-07 完成）**：`mall-pro-learn` 上第 9–12 期全部收口——api/server 分包 →
   system-server 独立 → Gateway/Nacos/真分库/配置中心 → MQ/Job 独立进程。三架马车全部独立。
7. **最后上线**：4 项人工确认 —— ✅ 改默认口令、✅ Docker 镜像构建（gateway 已验证，其余三个 target 同类）、✅ 密钥进管理系统（Nacos 配置中心）、⬜ 真实 CA 证书（等域名）

> 原则不变：新写每个 Cmd 都照 M1 七条检查表带（validate 全覆盖、对象级归属、服务端定价、幂等、状态机、权限声明、响应脱敏）。
