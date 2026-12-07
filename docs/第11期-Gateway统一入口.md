# 第 11 期 · Gateway 统一入口（进行中）

> 状态：①③②④ 已完成（2026-12-07）；⑤ 真分库、⑥ 配置中心待做。

## 一、当前架构

```
浏览器 / Vite(5174)
        │  /app/**（Vite proxy → 48080）
        ▼
mall-gateway（48080，WebFlux）── 注册到 Nacos ──┐
        │ lb:// 按服务名解析                     │
        ├── system:/tenant:/audit:*  + auth.login/whoami/context.echo
        │        ▼ lb://mall-system-server（8090，持 sys_* 表）
        └── 其余 /app/** ▼ lb://mall-pro-learn（8089，业务域）

Nacos（8848 HTTP / 9848 gRPC，standalone + Derby）
三个实例：mall-gateway:48080 / mall-pro-learn:8089 / mall-system-server:8090
```

## 二、已完成改动

| 文件 | 内容 |
|---|---|
| `backend/pom.xml` | BOM（Cloud 2023.0.1 + Alibaba 2023.0.1.0）；`<module>mall-gateway</module>` |
| `backend/mall-server/pom.xml`、`mall-system-server/pom.xml` | `nacos-discovery`（无 version，BOM 仲裁） |
| 两个 `application.yml` | `spring.cloud.nacos.discovery.server-addr: ${NACOS_ADDR:127.0.0.1:8848}` |
| `backend/mall-gateway/`（新增） | `pom.xml` / `GatewayApp.java` / `application.yml` |
| `frontend/vite.config.js` | `/app` 代理 8089 → **48080** |
| `ContextPropagationFilterTest.java` | mock 网关，去掉"8090 没启动才返回 502"的外部依赖 |

## 三、踩过的坑（都是版本差异，值得记）

1. **网关 starter 坐标**：Spring Cloud 2023.0.1 → Gateway 4.1.2 → 只能用 `spring-cloud-starter-gateway`。
   `spring-cloud-starter-gateway-server-webflux` 是 Gateway 4.3+（Spring Cloud 2025，yudao 用的栈）才有的名字，写错会报 `version is missing`。
2. **路由配置层级**：4.1.x 是 `spring.cloud.gateway.routes`；4.3+ 才是 `spring.cloud.gateway.server.webflux.routes`。层级写错**不报错但路由静默失效**。
3. **服务名必须精确匹配**：主服务注册名是 `mall-pro-learn`（不是模块目录名 `mall-server`），所以业务域路由写 `lb://mall-pro-learn`。
4. **Gateway 不解析 JWT**：WebFlux 栈不能复用 servlet 的 `JwtAuthFilter`。Authorization 头原样透传，下游各自验签——system-server 的 JwtAuthFilter 本来就能独立解析（含 permissions/roles/userType），所以直连可行，不需要注入内部令牌。
5. **v1/v2 OpenAPI 在 Nacos 3.2.4 已移除**（501/404）；查注册实例用 `/nacos/v3/client/ns/instance/list?serviceName=...&groupName=DEFAULT_GROUP&namespaceId=public`。

## 四、验证记录（2026-12-07）

- `mvn -q -DskipTests package`：exit=0，`mall-gateway-0.0.1.jar` 45MB。
- Nacos 控制台/v3 API：三实例注册成功且 `healthy=true`，metadata `preserved.register.source=SPRING_CLOUD`。
- 经 Gateway（48080）四类请求全部 200：`auth.login`、`auth.whoami`、`system.context.echo`、`goods:list`、`system:user:list`、`tenant:list`。
- **故障隔离实测**：杀掉 system-server(8090) → 经 Gateway 的 system 域请求 500（无可用实例），业务域 `goods:list` 仍 200；Nacos 实例列表立刻摘除该实例。重启后自动重新注册、请求恢复 200。
- 全量测试：41 + 19 + 0 = **60/60 全绿**。
- 前端 Vite 代理已指向 48080（需重启 `npm run dev` 生效）。

## 五、④ SystemGateway 下线（2026-12-07 完成）

| 改动 | 说明 |
|---|---|
| 删除 `mall-server/config/SystemGateway.java` | 二跳转发彻底移除，主服务不再认识 system 域命令 |
| `AppController.java` | 移除构造器注入 + `shouldForward` 转发分支（原 98-109 行）。绕过 Gateway 直连 8089 请求 `system:*` 现在明确 404，不再隐式代理 |
| 新增 `GatewayAuditFilter.java` | proxy 审计落到 Gateway：WebFilter 用 `doFinally` 记结构化日志 `GATEWAY_AUDIT source=proxy serviceCode=... status=... costMs=...`。Gateway 是 WebFlux 无 JDBC，不写业务库；system-server 的 `source=local` 继续落 `sys_audit_log`，双写语义保留 |
| `SysUser.java`（两份副本） | `password` 加 `@JsonIgnore`：只影响 JSON 输出，不影响 MyBatis 读写与登录验密。一处修复堵住所有返回 SysUser 接口的泄露 |
| `ContextPropagationFilterTest.java` | 删掉 mock SystemGateway（类已删），测试回归纯前置件验收：伪造头 403 |

**验证**：
- `system:user:list` 响应已无 `password` 字段（实测）
- 绕过 Gateway 直连 8089 请求 `system:user:list` → `{"code":404,"msg":"不认识这个命令"}`（显式失败）
- 双写实测：Gateway 日志 6 条 `source=proxy`，`sys_audit_log` 8 条 `source=local`
- 全量测试 60/60 全绿；四服务端到端冒烟全通过

## 六、遗留 / 下一步

1. 真分库（sys_* 独立库）—— 第 ⑤ 项
2. 配置中心（密钥进 Nacos）—— 第 ⑥ 项
3. Gateway 模块暂无单测；建议补一组路由规则测试（serviceCode → service name 映射）
4. `/actuator/gateway/routes` 在 4.1.x 需要额外端点配置，当前只暴露 health/info；不影响功能，需要可观测性时再开
5. `RequestEvent.asProxy()` 与 `sys_audit_log.source=proxy` 列保留（历史数据兼容），但运行时已不再由 Java 代码写入 proxy；Gateway 的 proxy 记录在日志里，需要在审计平台做跨源关联时用 serviceCode + 时间窗对齐
