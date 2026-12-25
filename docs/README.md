# 文档索引

`docs/` 下的文档来自两个项目，2026-12-05 合并到同一目录。两边文件名不冲突，所以平铺存放；
原本各个 docs/… 形式的相对引用在合并后仍然指向本目录，无需改写。
`mall-pro` 原 `docs/` 目录保留不动，本目录是复制到 GitHub 的集中副本。

## 来自 mall-pro（本体 / 参考答案库）

| 分类 | 文档 |
|---|---|
| 架构与进度 | `ARCHITECTURE.md` |
| 多租户与移植 | `MULTI_TENANT_NOTES.md`、`SECKILL_PORTING.md` |
| 安全与应急 | `SECURITY_HARDENING.md`、`PENTEST_CHECKLIST.md`、`INCIDENT_RESPONSE.md`、`参数校验注解化改造.md`（P2-7：Map→注解 DTO 校验桥接，堵住数量负数/超大分页）、`登录防爆破改造.md`（P2-5：Redis 失败计数+临时锁定，两登录入口） |
| 检查表 | `M1_ADDRESS_CHECKLIST.md`、`M1_SECKILL_CHECKLIST.md`、`M2_CHECKLIST.md` |
| 设计 | `SECKILL_DESIGN.md`、`TRI_CARRIAGE_PLAN.md` |
| 部署 / 压测 | `deploy/`、`loadtest/` |
| 报告 / 配图 | `MALL_PRO_REPORT.html`、`preview-login.png` |

## 来自 mall-pro-learn（填空练习版 / 本仓库）

| 分类 | 文档 |
|---|---|
| 基础体系 | `RBAC设计文档.md`、`第①步变更说明-serviceCode常量化.md` |
| 架构与进度 | `FEATURE_STATUS.md`（§1 本体历史口径，§2 起以 learn 为准；已订正归类与页面数）、`第12期后-验收清单与文档订正变更说明.md`（三笔文档提交的变更说明与冒烟验证）、`功能验收清单.md`（三端 + 四进程全功能 10 组验收项、判定标准与一键脚本速查）、`2026-12-25-功能验收与交付总结.md`（今日 9 笔提交、§1~§10 实测结论、发现并修复的问题、未完成与边界） |
| 路径与技术栈 | `项目路径与技术栈地图.md`（根目录/后端 6 模块/三份前端目录含弃用单体版 `frontend/` 的完整路径地图，附 JDK/Boot/Cloud/MyBatis-Plus/MySQL/Redis/Nacos/ES+IK/Docker/Vue/Element Plus/axios/Vite 与 OWASP/OSV 等实测版本及对应路径） |
| 租户管理 | `租户管理开发文档.md`、`租户管理变更说明.md` |
| C 端体系 | `C端业主体系开发文档.md`、`收货地址变更说明.md`、`三端UI拆分说明.md`、`三端业务链路验收清单.md`（从注册到收货的端到端实测清单 + 隔离验证 + 商家发货必须用 shopadmin 的坑）、`商家订单列表缺口修复.md`（order:merchantList 按 tenant 查本商户全部订单，含业主单）、`三端数据汇报与权限隔离详解.md`（三端实测数据快照 + 5174/5175 四道隔离锁 + 越权矩阵） |
| 分期汇报 | `第5期交易域汇报.md`、`第6期秒杀汇报.md`、`第7期-三马车架构视图.md` |
| 评审与改进 | `三端改进建议与开源对比.md`（代码评审 + 主流开源商城横评，含 FEATURE_STATUS 失真订正） |
| 安全加固 | `强制改密闸门防御与兜底.md`（开发端/运维端防御手段、启动 fail-fast、改密限流阈值 3、体检项）、`SpringBoot升级与依赖扫描.md`（Boot 3.2.5→3.5.7→4.0.11 版本矩阵、Boot 4 整套升级与 8 项适配、OWASP 依赖扫描）、`refresh令牌改httpOnlyCookie改造.md`、`请求签名与nonce防重放改造.md`、`用户维度限流改造.md`、`A01归属覆盖与设备限流及响应脱敏改造.md`、`默认口令强制改密与按钮级权限改造.md`、`上线前配置收敛与安全事件告警.md`（M2 收尾三项：`SecretPreflight` 生产 fail-fast + 四模块 `prod` profile 收敛、网关 HSTS/安全响应头 + `useSSL=true`、7 类安全事件代号埋点与 `deploy/security-alert.ps1` 告警规则）、`M3-证书truststore与最小权限DB账号.md`（M3 两项落地：JDBC 链校验 + 三账号表级授权与 `REQUIRE SSL`）、`M3-渗透自查与应急预案清单.md`（learn 侧 40+ 检查项与 11 个应急场景，2026-12-24 已用 `deploy/penetration-selfcheck.py` 实测：签名段 47 项 / 基线段 41 项均 0 FAIL，附备份恢复复演结果） |
| 稳定性 | `超时机制设计说明.md` |
| 代码导读 | `REDIS_CODE_GUIDE.md`（Redis 在后端的使用：Lua 预减 / 令牌桶 / Stream 消费的真实代码与位置）、`ES搜索改造.md`（goods:list 迁 ES 搜索 + Stream 异步同步 + 自动降级 MySQL + IK 中文分词与相关性排序） |
| 部署演练 | `deploy/本地HTTPS演练.md`（不买域名/不备案，本机自签证书 + SAN + 信任链 + 8443 网关的完整 HTTPS 演练）、`deploy/owasp-baseline-report.md`（OWASP 正式基线三轮对比，Boot 4 后 170→66→4，§四为当前状态）、`deploy/osv-baseline-report.md`（OSV 快速基线，当前 0 命中） |

> 项目总入口见仓库根目录 `README.md`；租户停用禁登录的实现说明在 README「租户停用禁登录（已完成）」小节。
