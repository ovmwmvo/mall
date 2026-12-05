# 第 9 期：api / server 分包说明

> 2026-12-05 · mall-pro-learn
> 对应 `TRI_CARRIAGE_PLAN.md` §4 第 9 期；三架马车第一驾的"契约与实现分离"
> 验收目标：Maven 多模块编译通过，server 不反向依赖 api 之外的模块

---

## 一、做了什么

把原来的单 Maven 工程 `backend/` 拆成父工程 + 两个子模块：

```
backend/
├── pom.xml              ← 父工程（packaging=pom，只聚合 + 管版本）
├── mall-api/            ← 契约模块（8.3K，零框架依赖）
│   └── src/main/java/com/mallpro/
│       ├── cmd/{Cmd,MiniCmd}.java
│       └── common/{ServiceCodes,R,BizException,PageResult}.java
└── mall-server/         ← 实现模块（41M fat jar）
    ├── src/main/java/com/mallpro/{cmd,entity,mapper,service,config,security,tenant,mq,event,common}
    ├── src/main/resources/{application.yml,*.lua,db/*.sql}
    └── src/test/java/...（全部 58 个用例）
```

**关键取舍：包路径 `com.mallpro.*` 一个字没改。** 契约类从 server 搬到 api 后仍叫
`com.mallpro.cmd.Cmd` / `com.mallpro.common.R`，所以 server 那 40+ 个文件的 import
一行都不用动——改动面压到最小，也避免了一次性大重构的回归风险。

---

## 二、为什么这样切：依赖方向是唯一标准

api 里放什么，不看"这个类重不重要"，只看一条：**调用方和实现方是否都认识它**。

| 类 | 归属 | 理由 |
|---|---|---|
| `Cmd` / `MiniCmd` | api | 命令接口和注解是调度契约；将来 Facade 调下游服务时依赖的就是它 |
| `ServiceCodes` | api | serviceCode 是前后端 + 服务间唯一契约 |
| `R` / `BizException` / `PageResult` | api | 统一信封，调用方解析响应必须认识 |
| `BaseCmd` / `CmdRegistry` / `AppController` | server | 依赖 Spring + 运行时上下文，是"实现"不是"契约" |
| `entity` / `mapper` / `service` / `security` / `tenant` / `mq` / `event` | server | 实现细节；契约层不该泄漏 ORM、Redis、安全链 |

**校验方式**（不靠肉眼）：

```bash
grep -rh '^import' mall-api/src/main/java --include='*.java' | sort -u
# 结果只有 java.* + lombok.Data

grep -rn 'import com.mallpro.\(entity\|mapper\|service\|config\|security\|tenant\|mq\|event\)' mall-api/src/main/java
# 结果为空 → 没有反向依赖
```

---

## 三、踩到的唯一硬骨头：PageResult 的 ORM 耦合

原 `PageResult.of(IPage<T>)` 参数是 MyBatis-Plus 的 `IPage`。若整个类搬进 api，
等于把契约模块绑死在 MP 上——"调用方只依赖 api"就成空话（调用方也会被 MP 污染）。

**解法：拆成"纯契约 + 适配层"两层**

1. api 的 `PageResult` 只留 POJO + 通用工厂 `of(records, total, current, size)`
2. server 新增 `common/PageResultUtil.of(IPage<T>)`，做 `IPage → PageResult` 转换
3. 6 个调用点（goods/order/user/role/tenant/audit 的 ListCmd）从 `PageResult.of(` 改成 `PageResultUtil.of(`

这层的价值：将来分页换 MyBatis 原生 / JPA / 别的框架，只改 `PageResultUtil` 一个文件，契约不动。
这就是"脏活隔离在边界内"的具体样子。

---

## 四、验证记录

| 项 | 结果 |
|---|---|
| `mvn clean test`（父 pom 聚合） | exit=0，**58/58** 用例通过（与原单模块时一致） |
| `mvn package -DskipTests` | exit=0；`mall-api-0.0.1.jar` 8.3K、`mall-server-0.0.1.jar` 41M |
| api jar 内容 | 精确 6 个契约 class，无框架依赖 |
| server fat jar | `BOOT-INF/lib/mall-api-0.0.1.jar` 正确内嵌；`PageResultUtil.class` 在 `BOOT-INF/classes` |
| `java -jar mall-server-...jar` 启动 | 正常；登录 200、伪造内部头 403、无 token 401 |
| 前端 `npm run build` | 不受影响（serviceCode 契约字符串零变化） |
| api 模块依赖方向 | 只有 JDK + Lombok，零反向依赖 |

---

## 五、留给你练的下一步（第 10 期预告）

第 9 期只解决了**编译期依赖方向**，运行上还是**一个进程、一个库**。
第 10 期才是真正抽 `system-server` 独立进程：把 `cmd/system/*` + `cmd/tenant/*` +
`cmd/audit/*` 连同 `Sys*` 实体与 Mapper 搬进独立启动类，网关按 `system:*` / `tenant:*`
前缀路由。

但注意 `docs/第7期-三马车架构视图.md` §9.3 的闸门结论：**三条条件未同时成立前，
不建议走到第 10 期**。第 9 期停在"保留一键跑通，同时把边界画清楚"，正是这份判断的落点。

---

## 六、常用命令（路径变了，记一下）

| 操作 | 原路径 | 现在 |
|---|---|---|
| 全量测试 | `mvn -f backend/pom.xml test` | 不变（父 pom 聚合） |
| 只测实现 | — | `mvn -f backend/mall-server/pom.xml test` |
| 只编契约 | — | `mvn -f backend/mall-api/pom.xml install` |
| 启动 | `mvn spring-boot:run`（在 backend） | `java -jar backend/mall-server/target/mall-server-0.0.1.jar` |
| 测试报告 | `backend/target/surefire-reports/` | `backend/mall-server/target/surefire-reports/` |
