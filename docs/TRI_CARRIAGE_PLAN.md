# 三架马车实施路线（第 8 期）

> 用户问题：MC 是不是太老了？是不是只需要参考它的微服务，或 ruoyioffice / ruoyiplus 的微服务？
> 多用户三者哪个好？去实现三架马车。
>
> 术语沿用 `第7期-三马车架构视图.md`：
> **三架马车 = ① 微服务 ② 消息队列 ③ 定时任务**。

---

## 1. 三个判断问题的结论

### ① MC 是不是太老了？——是，但要分清"老在哪"

| 层面 | 评价 | 是否还抄 |
|---|---|---|
| 技术栈 | Eureka（Netflix 已进入维护模式）、fastjson、tk.mybatis、`JSONObject` 弱类型、2017-2020 年代码风格 | **一行都别抄** |
| 工程结构 | 13 个 `service-*` 按业务域切分、`api/server` 分离、`service-api` 统一网关 | 边界划分思想可以抄 |
| 领域建模 | 小区 / 商户 / 费用 / 数据权限 `dataPrivilege` 的抽象 | 只抄概念，不抄实现 |

**结论**：MC 的价值是"一张画好线的地图"，不是"可以照着写的代码"。
它连 `tenant_id` 都没有，靠 `storeTypeCd` + `communityId` 手工隔离，多用户这件事上反而是三者最弱的。

### ② 参考谁的微服务？——ruoyioffice（yudao-cloud），不是 MC，也不是 ruoyiplus

先纠正一个事实（前面几轮我说它是单体，错了）：

| 项目 | 真实形态 | 能否参考微服务 |
|---|---|---|
| **ruoyioffice** | **yudao-cloud 微服务版**：22 个 `XxxServerApplication`、`yudao-gateway`（Spring Cloud Gateway）、Nacos `127.0.0.1:8848`、路由 `grayLb://system-server`。另有 `yudao-server` 单体聚合入口，两套跑法共存 | ✅ **抄它** |
| MicroCommunity | Eureka + 15 个启动类 | ⚠️ 只抄边界，别抄栈 |
| RuoYi-Vue-Plus | **单体框架**（Gitee README 明确写"重写 RuoYi-Vue"，微服务版是另一个仓库 RuoYi-Cloud-Plus）；本地 `ruoyiplus/` 只有笔记和小程序登录扩展，没有后端源码 | ❌ 没有微服务可参考 |

ruoyioffice 最妙的一点：**同一套代码既能单体跑（`yudao-server`）又能拆开跑（各 module-server + Gateway + Nacos）**。
这正好是三架马车"渐进撑开"的最佳模板——不用一次性推倒重来。

### ③ 多用户三者哪个好？——ruoyioffice，且本期已经照它落地

| 能力 | MC | ruoyioffice | RuoYi-Vue-Plus |
|---|---|---|---|
| 租户隔离 | 业务字段手工 | **MP 租户插件自动拼 SQL** | MP 租户插件 |
| 越权防护 | — | **TenantSecurityWebFilter 比对租户** | Sa-Token 会话 |
| 双端用户 | — | **admin 端 / app 端两套** | sys_user + 客户端管理 |
| 会话可踢人 | — | OAuth2 令牌表 | Sa-Token Redis |

本期已按 yudao 落地：租户插件 + 命令级权限，见 `docs/MULTI_TENANT_NOTES.md`。
RuoYi-Plus 值得抄的是**会话与限流组件**（Sa-Token / Lock4j / Redisson），不是认证体系整体——
整套换掉会把刚做完的 JWT + 租户上下文推翻，代价大于收益。

---

## 2. 三架马车现状：缺的只有第一驾

来自 `mall-pro-learn` 第 7 期的代码事实盘点：

| 三驾 | 现状 | 结论 |
|---|---|---|
| ① 微服务 | `cmd/` 已按 5 个域分包、26 个 serviceCode，但**单进程、单库、无 api/server 分离** | 唯一缺口 |
| ② 消息队列 | Redis Stream 全套：消费组、手动 ACK、Pending、XCLAIM、死信、Lua 回补 | 成品 |
| ③ 定时任务 | 2 个 `@Scheduled`：60s 对账 + 120s 补偿，带预算与幂等 | 成品 |

> **所以"实现三架马车"不是再加三样东西，而是沿进程边界把第一驾撑开。**
> 第二、三驾只需要把 producer / consumer / job 挪到各自进程，逻辑不用重写。

---

## 3. 本期落地：第一驾的前置件（上下文透传 + 防伪造）

拆微服务最先撞上的不是注册中心，是 **ThreadLocal 跨进程丢失**：
`TenantContext` / `UserContext` 都是线程局部变量，服务 A 调服务 B 时不会自动带过去。
第 7 期文档 §六③ 已经点名这个坑，本期把它做成可运行代码。

### 新增代码

| 文件 | 作用 |
|---|---|
| `tenant/ContextPropagation.java` | 内部请求头常量 + 出站注入工具 |
| `tenant/ContextPropagationFilter.java` | 入站：合法内部调用还原上下文；**外部伪造头一律 403** |
| `cmd/system/ContextEchoCmd.java` | 模拟下游服务，回显当前租户/用户，用于验证 |

### 契约

```
服务 A 出站（ContextPropagator.apply）
  X-Mall-Internal-Token: <配置密钥>      证明是内部调用
  X-Mall-Tenant-Id:      1
  X-Mall-User-Id:        2
  X-Mall-Username:       shopadmin
  X-Mall-Permissions:    goods:list,order:list
        ↓
服务 B 入站（ContextPropagationFilter）
  校验令牌 → 还原 LoginUser + TenantContext → 租户插件照常自动拼 SQL
```

### 为什么必须防伪造

如果网关不剥离外部的 `X-Mall-Tenant-Id`，任何人带个头就能伪装成别的租户——
这比没有多租户更危险。yudao 的做法是 `TenantSecurityWebFilter` 比对
"header 里的租户" 与 "登录用户的租户"，不一致直接 403。
这里更严格：**外部请求只要带了 `X-Mall-*` 头就拒绝**，内部头只信任带密钥的调用。

### 实测（8088）

```
外部请求伪造 X-Mall-Tenant-Id: 2              → 403 禁止伪造内部上下文头
内部头(密钥) tenant=2 + goods:list → goods.list → 只见 tenant 2 的数据
无内部头、正常 JWT 登录                     → 行为不变，租户插件按 JWT 拼条件
```

---

## 4. 后续分期（真拆进程时的顺序）

| 期 | 内容 | 参考 | 验收 |
|---|---|---|---|
| 8（本期） | 上下文透传 + 防伪造 | yudao TenantSecurityWebFilter | 跨"逻辑服务"调用租户不丢、伪造被拒 |
| 9 | `api` / `server` 分包：把 `cmd/` 的入参出参抽成契约模块，调用方只依赖 api | MC 三件套 + yudao `yudao-module-*-api` | Maven 多模块编译通过，server 不反向依赖 |
| 10 | 抽第一个服务 `system-server` 独立进程（持 `sys_*` 表） | yudao `system-server` + Nacos | 两个进程、网关按 serviceCode 路由 |
| 11 | 加 Gateway + Nacos，去掉单体聚合入口 | yudao-gateway `grayLb://` | 关掉任一实例，其余仍可用 |
| 12 | MQ consumer / 定时任务挪进独立进程 | 现有 Redis Stream + @Scheduled | 消费者重启后 Pending 能认领重放 |

**不建议跳过 8 直接上 Nacos**：上下文没解决就拆进程，表现是"接口能调通但数据全串租户"，
排查成本远高于先做这一步。

> 注（2026-12-05 修正）：本文第 3 节的前置件当初**做在了本体 `mall-pro`**（它带 M2/M3 安全链，
> 前置件的告警接的是 `SecurityEventService`），而 MQ / 定时任务成品在 `mall-pro-learn`——
> 两条线各有半套，与"真拆对象应是 learn"的原文结论矛盾。
> 现已把前置件移植到 learn（告警降级为 Slf4j，防伪造行为不变），learn 具备拆分基础。
> 真拆对象仍是 **mall-pro-learn**；本体定位"参考实现 + M2/M3 安全链 + 文档"。
> 两条线用同一套契约，别各写各的。

---

## 5. 一句话回答

**MC 老了，老在栈不老在图；微服务抄 ruoyioffice（它本来就是 yudao-cloud + Nacos + Gateway），
MC 只借边界，ruoyiplus 没微服务可抄；多用户三者里 ruoyioffice 最好且本期已照它落地。
三架马车的第二、三驾已经是成品，实现它 = 把第一驾沿进程边界撑开，
而第一步就是本期做的"上下文透传 + 防伪造"。**
