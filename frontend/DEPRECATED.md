# ⚠️ 此目录已弃用（2026-12-10）

**不要在这里写代码、不要启动它。**

三端 UI 已拆成两个独立 Vue 应用：

| 新目录 | 端口 | 用途 |
|---|---|---|
| [`../frontend-admin/`](../frontend-admin/) | 5174 | 平台 / 商户后台 |
| [`../frontend-mall/`](../frontend-mall/) | 5175 | C 端业主商城 |

## 为什么弃用

原来三端共用一个应用，靠「后端白名单 + 前端路由守卫」两层隔离。权限边界是可靠的
（后端 `AppController` 白名单仍是最终裁判），但前端有个根本问题：**同一 origin 下
localStorage 共享**，业主和管理员的 token 会互相覆盖；打包产物也是一整块，后台改一行
业主端就得重新发版。

拆成两个应用后：不同端口 = 不同 origin = localStorage 天然隔离，各自独立构建/部署/回滚。

## 为什么还留着

1. **历史文档里的 `frontend/src/**` 路径指的是这里**——删了那些文档的引用就全断了
   （`C端业主体系开发文档.md`、`租户管理变更说明.md`、`收货地址变更说明.md`、
   `M1_ADDRESS_CHECKLIST.md`、`M2_CHECKLIST.md`、`第11期-Gateway统一入口.md` 等）。
2. 作为拆分前的对照基线，方便比对"某个页面拆分后有没有丢功能"。

## 端口冲突提醒

本目录的 `vite.config.js` 仍写着 `port: 5174`，与 `frontend-admin` 相同。
**保留原样是为了不改历史快照**——但这意味着如果你误启动了它，`frontend-admin` 就起不来（或反过来）。
看到 5174 被占用时，先确认跑的是哪个进程。

详见 [`../docs/三端UI拆分说明.md`](../docs/三端UI拆分说明.md) 和
[`../docs/deploy/STARTUP.md`](../docs/deploy/STARTUP.md) §3。
