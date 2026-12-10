# 三端 UI 拆分说明（2026-12-10）

## 一句话

前端从「一个 Vue 应用 + 两套 Layout + 路由守卫隔离」拆成**两个完全独立的 Vue 应用**：
`frontend-admin`（管理后台，5174）和 `frontend-mall`（业主商城，5175）。

## 为什么拆

原来三端共用一个应用，靠两层隔离：

- 后端：`AppController` 白名单挡住 member token 调后台命令（403）——**真正的权限边界**
- 前端：路由守卫看 `localStorage.mall_user_type`，member token 手输后台 URL 弹回 `/mall/home`

这套能用，但有个根本问题：**同一 origin 下 localStorage 共享**，业主和管理员的 token 会互相覆盖；
而且打包产物是一整块，后台改一行代码业主端也得重新发版。拆成独立应用后：

- 不同端口 = 不同 origin = localStorage 天然隔离
- 各自独立构建、独立部署、独立回滚
- 后端白名单不变，仍是权限的最终裁判

## 目录与端口

| 目录 | 端口 | 路由前缀 | 页面 |
|---|---|---|---|
| `frontend-admin/` | 5174 | `/`、`/system/**`、`/goods/**`、`/order/**`、`/seckill/**` | Dashboard、用户/角色/菜单/租户/审计、商品、订单、秒杀配置 |
| `frontend-mall/` | 5175 | `/mall/**` | 首页、详情、购物车、结算、订单、地址、秒杀 |
| `frontend/`（历史） | — | — | 原单体版，**保留但不再维护**，历史文档里的 `frontend/src/**` 都指它 |

两个应用都：
- `baseURL: '/app'`，Vite 代理到 Gateway 48080（后端按 serviceCode 分流，这段没变）
- 有各自完整的 `src`（复制而非 npm 共享包——学习项目简单直白优先）
- 有自己的 `package.json` / `package-lock.json` / `vite.config.js` / `node_modules`

## 关键设计点

### 1. `api/request.js` 各自一份

它 `import router from '../router'` 用于 401 时跳登录页。两个应用的 router 不同，所以这个文件
**不能共享**。改 401 行为时要改两处。

### 2. `store/user.js` 行为不同

- admin：`login()` 走 `auth.login`，`restore()` 调 `whoami()` 刷新身份
- mall：`login()` 走 `member.login`，`restore()` **只读 localStorage 缓存**——
  没有 `member.whoami` 命令，业主 token 调 `auth.whoami` 会被 403

### 3. 路由前缀保留 `/mall`

`frontend-mall` 的路由仍是 `/mall/home` 这种（没去掉前缀），所以页面里已有的
`router.push('/mall/xxx')` 一行都不用改。附带好处：将来若与后台同域部署，
可以直接用路径分流（`/mall/*` → mall 应用）。

### 4. 登录页各留一个 tab

- admin 的 Login.vue：只有管理后台 tab（admin / shopadmin）
- mall 的 Login.vue：只有业主 tab + 注册业主按钮

### 5. 本地存储 key

两端不同 origin，以下 key 互不干扰：
`mall_token`、`mall_user`、`mall_user_type`

如果将来部署到**同一域名不同路径**（而非不同子域），localStorage 会共享，
届时需要给 key 加前缀（如 `admin_token` / `mall_token`）。

## 验证

```
frontend-admin  npm run build  ✓ built in 6.21s
frontend-mall   npm run build  ✓ built in 7.97s
```

后端 64/64 测试不受影响（纯前端拆分）。

## 启动

见《deploy/STARTUP.md》§3.4。简单说：两个终端分别 `npm run dev`，
打开 `http://localhost:5174`（后台）和 `http://localhost:5175`（商城）。

## 未做 / 后续

- 独立域名部署（需要你提供域名 + Nginx 配置）
- 共享组件抽取（目前两套代码有重复，如 el-card 登录卡片样式；学习阶段刻意不抽象）
- 原 `frontend/` 是否删除：目前保留，因为历史文档大量引用它；等文档迁移完可删
