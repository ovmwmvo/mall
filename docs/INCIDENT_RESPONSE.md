# 应急预案（M3 上线前）

> 整理日期：2026-12-03
> 适用范围：`mall-pro` 的认证 / 租户 / 交易 / 秒杀链路
> 原则：**先止血、再取证、最后修复**。所有操作留痕，不要在慌乱中直接删库删日志。

---

## 0. 应急通用流程

1. **发现与定级**：谁发现、什么时间、影响哪个接口 / 租户、是否有数据泄露或篡改。
2. **止血**：优先「限制访问面」（关接口 / 换密钥 / 封 IP），而不是「修根因」。
3. **取证**：保存应用日志、Redis 安全事件计数、DB 审计表 `sys_audit_log`、网关访问日志。
4. **修复与验证**：按下面各场景操作，修完跑一遍 `PENTEST_CHECKLIST.md` 对应项。
5. **复盘**：写清时间线、根因、影响范围、改进项。

**日志在哪查**（统一 traceId 贯穿）：
```bash
# 应用日志：按 traceId / [SECURITY] 过滤
grep -F "[SECURITY]" logs/mall-pro.log | tail -100
grep -F "<traceId>" logs/mall-pro.log

# Redis 安全事件小时计数
redis-cli --scan --pattern 'mall:security:event:*'
redis-cli GET mall:security:event:SIGN_REPLAY:2026120312

# DB 审计
mysql -umall_app -p mall_pro -e "SELECT * FROM sys_audit_log ORDER BY id DESC LIMIT 50;"
```

> **本仓库（mall-pro-learn）口径**：上面 `logs/mall-pro.log` 与 `mall:security:event:*` 是本体
> `SecurityEventService` 的落点，learn 侧没有安全事件表，告警改为结构化日志
> `[SECURITY_EVENT:XXX]`（`logs/*.out.log` + `GATEWAY_AUDIT status=`）。
> 统一入口是只读扫描器 `docs/deploy/security-alert.ps1`：按窗口统计 11 类事件的阈值，
> 退出码 1 触发推送，`-ListRules` 看规则表，`-Json` 供采集。
> 规则明细与代号含义见 `docs/上线前配置收敛与安全事件告警.md` §三；
> 本文各场景提到的 `TOKEN_TYPE_MISMATCH` / `INTERNAL_FORGED` / `RATE_LIMIT_DEGRADED`
> 在 learn 侧分别对应 `JWT_INVALID` / `INTERNAL_FORGED` / `RATE_LIMIT_DEGRADED`。

---

## 1. JWT secret 泄露

**症状**：出现大量异地登录、`auth.whoami` 返回非本人信息、M2 告警出现 `TOKEN_TYPE_MISMATCH` 突增。

**处置**：
1. 立即生成新 secret：`openssl rand -base64 48`。
2. 更新 `MALL_JWT_SECRET` 并**滚动重启**所有实例 —— 旧 token 全部失效，这是预期代价。
3. 清空 Redis 会话相关 key：
   ```bash
   # 先加载 .env.local 提供 $REDIS_PASSWORD；前缀已统一为 jwt:*（2026-12-21 订正旧键名 mall:refresh:* / mall:blacklist:*）
   set -a && . ./.env.local && set +a
   for p in 'jwt:refresh:*' 'jwt:refreshUser:*' 'jwt:refreshUsed:*' 'jwt:refreshFamily:*' 'jwt:blacklist:*' 'jwt:revokeBefore:*'; do
     redis-cli -a "$REDIS_PASSWORD" --scan --pattern "$p" | xargs -r redis-cli -a "$REDIS_PASSWORD" DEL
   done
   ```
4. 强制所有用户重新登录；检查 `sys_audit_log` 里的异常 `user_id` / `ip`。
5. 追查泄露源（源码仓库、.env、CI 日志、前端 bundle）。

**预防**：密钥外置（M2-⑤）、prod 启动预检拒绝默认值（M3）、定期轮换。

---

## 2. 内部调用令牌泄露

**症状**：出现来自非内网 IP 的内部头调用，或 `INTERNAL_FORGED` 告警激增。

**处置**（本项目已支持平滑轮换，无需中断服务）：
1. 生成新令牌，把它**追加**到 `MALL_INTERNAL_TOKENS`（逗号分隔，新旧并存）。
2. 逐个重启服务，确认新令牌可用。
3. 全部更新后，从 `MALL_INTERNAL_TOKEN` 移除旧令牌、从 `MALL_INTERNAL_TOKENS` 也要去掉旧值。
4. 重启后验证：旧令牌应返回 403，新令牌正常。
5. 检查网关层是否限制了内部 header 的来源 IP（应只允许服务网段）。

**预防**：`ContextPropagationFilter` 对新旧令牌双接受；轮换完成务必清理旧值。

---

## 3. 数据库账号 / 数据泄露

**症状**：异常大量 SELECT、非工作时间导出、`mall_app` 从陌生 IP 连接。

**处置**：
1. 改密码并更新 `MALL_DB_PASSWORD`，重启应用。
2. 用最小权限原则复核授权：
   ```sql
   SHOW GRANTS FOR 'mall_app'@'%';
   -- 应只有 USAGE + mall_pro.* 的 SELECT/INSERT/UPDATE/DELETE
   ```
3. MySQL 侧限制来源 IP（把 `%` 改成应用网段）。
4. 若确认数据外泄：按合规要求评估是否需通知用户 / 上报。
5. 从 `sys_audit_log` + MySQL general log 还原泄露范围。

**预防**：`docs/deploy/create-db-users.sh` 建最小权限账号；prod 预检拒绝 `root`。

---

## 4. 限流失效 / Redis 故障

**症状**：HTTP 429 消失、QPS 突增、日志出现 `RATE_LIMIT_DEGRADED`。

**处置**：
1. 先确认 Redis 连通：`redis-cli PING`。
2. 看降级日志：限流是 **fail-open**（组件故障不能拖垮全站），所以 Redis 挂了会放行所有请求 —— 这是设计取舍，不是 bug。
3. 临时在 Nginx / 网关加 IP 限流兜底。
4. 恢复 Redis 后清掉脏桶：`redis-cli --scan --pattern 'mall:rate:*' | xargs -r redis-cli DEL`。
5. 检查是否有慢命令 / 大 key 阻塞。

**预防**：监控 `RATE_LIMIT_DEGRADED` 告警，超过阈值立即电话通知。

---

## 5. 误删 / 误改数据

**症状**：订单消失、库存异常、活动配置被覆盖。

**处置**：
1. **不要直接对生产库跑恢复脚本**。先把最近备份导入临时库：
   ```bash
   FORCE_RESTORE=yes MALL_DB_NAME=mall_pro_restore_test \
     MALL_DB_PASSWORD=<pwd> bash docs/deploy/restore.sh <备份.sql.gz>
   ```
2. 在临时库里导出被误删的行：
   ```bash
   mysqldump --no-tablespaces -t mall_pro_restore_test trade_order \
     --where="id IN (...)" > recover.sql
   ```
3. 核对后只回灌这些行到生产库，避免整库覆盖造成二次伤害。
4. 秒杀场景特别提醒：`seckill.reset` 是**物理删除**待支付订单，prod 已用
   `reset-enabled=false` 关闭；若发现有人绕过，先查权限与操作来源。

**预防**：`docs/deploy/backup.sh` 每日备份保留 7 份；破坏性接口开关 prod 强制关闭。

---

## 6. 发现越权 / 改价漏洞

**症状**：用户 A 能看到 / 操作用户 B 的数据；订单金额与商品价不符。

**处置**：
1. 立即在 `AppController` 或网关层下线相关 `serviceCode`（比改代码快）。
2. `grep` 审计日志确认受影响的用户与订单范围。
3. 修复时把归属条件写进 **SQL 的 WHERE**（`AND user_id = UserContext.getUserId()`），
   金额一律取库表，不要读 params。
4. 补一个回归用例到 `PENTEST_CHECKLIST.md` 第 1 / 2 节。
5. 修复后重新跑对应用例再上线。

**预防**：M1 七条检查表随每个 Cmd 带；对象级归属是最容易漏的一条。

---

## 7. 应急联络与记录模板（占位，上线前填实）

| 角色 | 联系人 | 电话 | 备用 |
|---|---|---|---|
| 值班开发 | TBD | TBD | TBD |
| DBA | TBD | TBD | TBD |
| 安全负责人 | TBD | TBD | TBD |

**填写与响应规范（上线前硬性要求）**：

- 电话填可 7×24 接通的值机号码，备用填第二联系人或值班群/工单通道；三个角色均不得留 `TBD`，也不得由同一人兼任全部三岗。
- **通知顺序**：P0/P1 先叫值班开发止血，同步安全负责人定级与取证；涉及数据修复、锁表、备份恢复或回滚时再叫 DBA；P2 由值班开发单独处理并留记录。
- **响应时限**：P0 15 分钟内响应、30 分钟内给出止血动作；P1 30 分钟内响应、2 小时内止血；P2 当个工作日内处理。
- 填实本表后，同步更新 `docs/deploy/M3_CHECKLIST.md` 与 `docs/M3-渗透自查与应急预案清单.md` 中的「联络人 TBD」说明，并按场景 1 / 7 / 10 各做一次桌面推演、回填演练日期。

**事件记录模板**：
```
事件编号：
发现时间 / 发现人：
影响接口 / 租户 / 用户数：
定级（P0/P1/P2）：
止血动作与时间：
取证材料位置（日志 / traceId / 快照）：
根因：
修复与验证：
复盘改进项与负责人：
```
