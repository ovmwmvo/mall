# Spring Boot 升级与依赖扫描（2026-12-22）

## 一、升级结果

| 组件 | 升级前 | 升级后 |
|---|---|---|
| Spring Boot | 3.2.5 | **3.5.7** |
| Spring Cloud | 2023.0.1 | **2025.0.0** |
| Spring Cloud Alibaba | 2023.0.1.0 | **2025.0.0.0** |
| Nacos Client | 2.3.2 | 随 Alibaba BOM 升级（3.x） |
| Java / MyBatis-Plus / JJWT | 21 / 3.5.7 / 0.12.5 | 不变 |

改动集中在 `backend/pom.xml` 的 parent 版本与两个 BOM 属性；`parent` 统一管理其它依赖版本，子模块无需逐个改。

## 二、版本矩阵踩坑：Boot 4 走不通，别硬升

一开始直接试 **Boot 4.0.5 + Cloud 2025.0.0 + Alibaba 2025.0.0.0**，编译期要改两处：

- `@AutoConfigureMockMvc` 从 `org.springframework.boot.test.autoconfigure.web.servlet` 移到
  `org.springframework.boot.webmvc.test.autoconfigure`，且 `spring-boot-starter-test` 不再传递它，
  要另外加 `spring-boot-starter-webmvc-test`；
- `ServerHttpResponse.getRawStatusCode()` 被移除，改 `getStatusCode().value()`。

编译过了，但**全量测试启动 Spring 上下文时全挂**，根因：

```
java.lang.NoSuchMethodError:
  'org.springframework.boot.ConfigurableBootstrapContext
   org.springframework.boot.context.config.ConfigDataLocationResolverContext.getBootstrapContext()'
  at com.alibaba.cloud.nacos.configdata.NacosConfigDataLocationResolver.getBindHandler(...)
```

即 **Alibaba 2025.0.0.0 的 Nacos ConfigData 实现仍依赖 Boot 3.x 的 API**，Boot 4 把该方法删了。
正确矩阵是 **Boot 3.5.x + Cloud 2025.0.x + Alibaba 2025.0.0.0**（Alibaba 2025.0.0.0 的 parent 是
`spring-cloud-dependencies-parent 4.3.0`，对应 Cloud 2025.0.x）。若要上 Boot 4，需整套换到
Cloud 2025.1.x + Alibaba 2025.1.0.0 并重新做兼容性回归，本轮不做（超出教学项目收益）。

**保留的向前兼容改动**（Boot 3.5 下也合法）：`@SpyBean` → `@MockitoSpyBean`（Spring Test 6.2 官方替代）、
`getRawStatusCode()` → `getStatusCode().value()`。

## 三、依赖扫描

后端父 pom 加 OWASP Dependency-Check 插件（不绑定生命周期，按需手动跑）：

```bash
cd backend
mvn org.owasp:dependency-check-maven:13.1.0:check
```

配置 `failBuildOnCVSS=7`（高危及以上直接失败）、`skipTestScope=true`、报告 HTML + JSON 落在各模块 `target/`。
首次运行会拉 NVD 漏洞库（几百 MB），CI 里应缓存 `~/.m2/repository/org/owasp`。

**本轮实测状态**：前端基线已跑（`npm audit --omit=dev` 两端均 0 漏洞）；后端插件已接入并验证命令可调用，
但首次 `mvn org.owasp:dependency-check-maven:13.1.0:check` 在 NVD 数据拉取阶段 17 分钟无进展，
未产出基线报告，已终止后台任务并确认无残留进程。生产/CI 要出后端基线，需配 NVD API key
（`-DnvdApiKey=...`）并缓存漏洞库，或改走离线 NVD 镜像；**不能把"已接入"当成"已扫出 0 漏洞"**。

前端两端基线：

```bash
cd frontend-admin && npm audit --omit=dev   # found 0 vulnerabilities
cd frontend-mall  && npm audit --omit=dev   # found 0 vulnerabilities
```

## 四、验证

- `run-tests.ps1` 三模块全绿：**161 例 0 失败 0 错误**（mall-server 98 / mall-system-server 61 / mall-job-server 2）；
- 两端 `npm run build` 通过；
- 停旧 jar → 重新 `package` → `start-all.ps1` 起四个服务（`.env.local` 的开发豁免让 fail-fast 跳过）；
- `health-check.ps1` 退出码 0，10 端口 + 5 探活全 OK；
- 经网关 48080 冒烟：`login 200`（`mustChangePassword=false`，开关仍关）、`whoami 200`、
  `goods:list 200`、`order:list 200`、`refresh 200`、**旧 refresh 复用 401**——Nacos 配置读取、
  Redis 会话、JWT 双 token、网关路由在升级后均正常。
- 前端 `npm audit --omit=dev` 两端 0 漏洞；后端 OWASP 首次扫描未完成（见 §三），待 CI 配 NVD API key 后补基线。

## 五、已知边界

- Boot 3.5.x 本身按公开资料在 2026-11 停止免费支持，本轮只是从明显过旧的 3.2.5 升到该分支最后一版；
  真正上 Boot 4 需 Cloud 2025.1.x + Alibaba 2025.1.0.0 整套再升，另行安排。
- OWASP 扫描依赖 NVD 在线数据；本机首次拉取 17 分钟无进展（NVD API 本身可达），
  未产出后端基线报告；离线环境/CI 需提前缓存数据库、配 NVD API key 或用离线 NVD 镜像。
- 升级后未改业务代码语义；`@MockitoSpyBean` 与 `getStatusCode().value()` 是 API 迁移，非功能变更。
