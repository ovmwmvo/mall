# ES 搜索改造：goods:list 从 MySQL LIKE 迁到 Elasticsearch（2026-12-23）

## 一、结论与选型

`goods:list` 由 MyBatis-Plus `selectPage + LIKE name` 改为 **ES 优先查询 + 自动降级回 MySQL**。
MySQL 仍是商品写入、事务与详情的真相源，ES 只承担列表搜索，避免把搜索引擎做成单点。

| 组件 | 版本 | 说明 |
|---|---|---|
| Elasticsearch 服务端 | **9.2.0** Windows zip（华为云镜像） | 解压至 `D:\elastic\elasticsearch-9.2.0`，单节点免鉴权（`discovery.type: single-node`、`xpack.security.enabled: false`），监听 `127.0.0.1:9200` |
| Elasticsearch Java 客户端 | **9.2.9**（Boot 4.0.11 自动管理） | `spring-boot-starter-elasticsearch` 自动配置 `ElasticsearchClient`，配置 `spring.elasticsearch.uris` |
| OpenTelemetry BOM | **1.69.1** | Boot 4 的 ES starter 传递引入 OTel 1.55.0 命中 2 条 GHSA，父 pom 最先声明 BOM 顶到 1.69.1，OSV 重回 0 |

**为什么服务端是 9.2.0 而客户端 9.2.9**：官方 `artifacts.elastic.co` 没有 9.2.9 的 Windows 包，
9.2.0 与 9.2.9 同属 9.2 系列，REST API 与 Java 客户端完全兼容（已端到端实测）。

## 二、数据流

```
商品写入 (goods:save / 未来商品管理命令)
   └─> MySQL goods_spu（真相源，事务落库）
         └─> GoodsIndexSyncPublisher 发 Stream 事件
               └─> goods:index:stream (独立流，与秒杀流隔离)
                     └─> mall-job-server: GoodsIndexConsumer
                           ├─ UPSERT / DELETE：按 id 覆盖写或删 ES 文档（幂等）
                           └─ REBUILD：从 MySQL 全量重灌索引
                                 └─> mall_goods_spu 索引
                                       └─> mall-server: GoodsListCmd
                                             └─> GoodsSearchService（异常自动降级 MySQL）

goods:list 查询
   └─> GoodsSearchService.search()
         ├─ 开关开且 ES 正常 → ES DSL 查询（status=1 + wildcard name + id 升序）
         └─ 开关关 / ES 不可用 / 查询异常 → 原 MyBatis-Plus 分页查询
```

**为什么用 wildcard 而不是 match**：ES 9 默认 standard 分析器把中文按单字切分，
`match "耳机"` 会因共享「机」字误召回「手机」。索引把 `name` / `subtitle` 设为 `keyword`，
用 `wildcard("*耳机*")` 精确等价于 SQL `LIKE '%耳机%'`，保证与原行为一致且测试断言稳定。
生产环境应安装 IK 分词器后改用 `text + match_phrase`，以获得相关性打分与更好性能。

## 三、代码位置

| 模块 | 文件 | 职责 |
|---|---|---|
| `mall-api` | `common/ServiceCodes.java` | 新增 `GOODS_SAVE = "goods:save"`、`GOODS_SYNC_INDEX = "goods:syncIndex"` |
| `mall-server` | `search/GoodsSearchService.java` | ES 查询 + 降级；`Optional.empty()` 表示回退 MySQL |
| `mall-server` | `search/GoodsIndexSyncPublisher.java` | 发布 UPSERT / DELETE / REBUILD 事件到 Stream |
| `mall-server` | `cmd/goods/GoodsListCmd.java` | 优先 ES，降级 MySQL，返回结构不变（前端零改动） |
| `mall-server` | `cmd/goods/GoodsSaveCmd.java` | 最小商品写入闭环，写 MySQL 后发同步事件（复用 `goods:list` 权限码） |
| `mall-server` | `cmd/goods/GoodsSyncIndexCmd.java` | 手动触发全量重建（幂等） |
| `mall-job-server` | `search/GoodsIndexService.java` | 建索引（含 mapping）、写/删文档、全量重建 |
| `mall-job-server` | `search/GoodsIndexConsumer.java` | 消费 Stream 事件 + 启动时异步全量对齐 |
| `mall-job-server` | `entity/GoodsSpu.java`、`mapper/GoodsSpuMapper.java` | 全量重建读取 MySQL 商品表 |

两进程的 `mall.search.es.*` 配置必须逐字一致：`index=mall_goods_spu`、
`stream-key=goods:index:stream`、`consumer-group=goods-index-group`。

## 四、配置项

| 变量 | 默认 | 作用 |
|---|---|---|
| `MALL_ES_URIS` | `http://127.0.0.1:9200` | ES 地址（`spring.elasticsearch.uris`） |
| `MALL_ES_ENABLED` | `true` | 总开关；`false` 时 `goods:list` 直接走 MySQL |
| `MALL_ES_INDEX` | `mall_goods_spu` | 索引名 |
| `MALL_ES_STREAM_KEY` | `goods:index:stream` | 同步事件流名 |
| `MALL_ES_CONSUMER_GROUP` | `goods-index-group` | 消费组名 |
| `MALL_ES_BOOTSTRAP` | `true` | job-server 启动时是否异步全量对齐索引 |

## 五、启动与验证

ES 单节点启动（已配好 `elasticsearch.yml`；**必须限制堆内存**）：

```powershell
# 默认 -Xms8g -Xmx8g 会把 16GB 本机内存挤爆，导致 Redis/Nacos/四服务/Vite 全停
$env:ES_JAVA_OPTS = '-Xms1g -Xmx1g'
& 'D:\elastic\elasticsearch-9.2.0\bin\elasticsearch.bat'
curl http://127.0.0.1:9200/_cluster/health
```

端到端实测结果（2026-12-23）：

- 启动 job-server 后索引自动创建并灌入 3 条种子商品：`手机 / 平板 / 耳机`
- `goods:list?name=耳机` → `code=200 total=1 names=['耳机']`（ES 命中）
- `goods:save` 新增 `ES同步测试耳机`（id=280）→ 3 秒内 Stream 同步 → ES 文档数 3→4 → 搜索 `name=ES同步` 命中
- `goods:syncIndex` 触发 REBUILD → 全量重建后文档数仍为 4
- **降级实测**：停掉 ES 进程后 `goods:list?name=耳机` 仍 `code=200`（返回 MySQL 结果 2 条）；重启 ES 后恢复
- 清理测试商品 id=280 并重建索引，最终 ES 恢复 3 条种子商品
- `health-check.ps1` 将 9200 列为**可选**项，ES 未启动时跳过不算失败
- 全量测试 **177/177 通过**（server 106 + system 66 + job 5，含 6 个新增 ES 单测）
- OSV **0 命中**（134 个运行时依赖）；OWASP 全模块 **`BUILD SUCCESS`**
- OWASP 抑制说明：ES 客户端族被 NVD 误映射为 `elastic:elasticsearch:9.2.9`（服务端 CPE），
  命中 37 个服务端 CVE（4 个 CVSS≥7 会触发 `failBuildOnCVSS=7`）；已在
  `backend/owasp-suppressions.xml` 按「artifact 名含 elasticsearch + 37 个具体 CVE」精确抑制。
  该 CPE 会在客户端族内部漂移（`elasticsearch-java` → `elasticsearch-rest5-client`），
  所以按族覆盖而非逐个 artifact。残余 `opentelemetry-api:1.69.1` 各 1 条
  `CVE-2026-54285`（5.3 中危，OSV 未收录），低于闸门阈值，保留在报告中可见、持续跟踪

## 六、已知边界

- ES 是**可选依赖**：没有 ES 时应用照常启动，`goods:list` 自动降级 MySQL，只是没有全文检索能力；
- 索引同步是**最终一致**（Stream 异步，实测秒级），强一致读仍走 `goods:detail` → MySQL；
- ~~当前 `name` 为 keyword + wildcard，语义等价 SQL LIKE 但不支持相关性排序~~
  → **2026-12-24 已升级 IK 中文分词与相关性排序**，见 §七；
- `goods:save` 是教学闭环命令，复用 `goods:list` 权限码，未做库存/上下架等业务校验，
  真实商品管理应另设命令与权限；
- `GoodsIndexConsumer` 消费失败不 ACK，消息留在 Pending；启动时异步全量对齐可兜平漂移。

## 七、IK 中文分词升级（2026-12-24）

### 1. 插件安装

官方包从 `https://get.infini.cloud/elasticsearch/analysis-ik/9.2.0` 下载（GitHub releases 与 `medcl` 旧地址已 404；版本必须与 ES 9.2.0 精确一致），解压到 `D:\elastic\elasticsearch-9.2.0\plugins\ik`（zip 为平铺结构，含 `plugin-descriptor.properties` 与 `config/*.dic`）。启动日志出现 `loaded plugin [analysis-ik]` 即生效。

### 2. mapping 与查询

- `GoodsIndexService`：`name` / `subtitle` 从 `keyword` 改为 `text`，`analyzer` 与 `searchAnalyzer` 均为 **`ik_max_word`**；
- `GoodsSearchService`：关键词查询从 `wildcard` 改为 `multi_match(name^3, subtitle, best_fields)`，按 `_score` 降序 + `id` 升序（无关键词时仍按 `id` 升序）；
- **为什么查询期也用 `ik_max_word` 而不是 `ik_smart`**：实测 `ik_smart("无线耳机")` 合成整词 `['无线耳机']`，而索引文本「无线蓝牙降噪耳机」的 `ik_max_word` 只切出 `['无线','蓝牙','降噪','耳机']`，整词匹配导致漏召回。索引与查询粒度一致后，`multi_match` 默认 OR 语义可精准召回并按命中词数打分。
- **mapping 变更必须重建索引**：调 `/app/goods:syncIndex` 发 REBUILD 事件（删旧索引 → 新建 IK mapping → 从 MySQL 全量灌入，异步秒级）。

### 3. 搜索复跑结果（经网关 48080）

- REBUILD 后 mapping 确认为 `text + ik_max_word`，`_analyze` 分出中文词组；
- 无关键词返回全部上架商品；搜「耳机」命中；
- 新增「IK分词测试-无线蓝牙降噪耳机」，Stream 同步后搜「无线耳机」「无线」均命中，且新商品（含全部词组）按相关性排第一；
- 清理测试商品并重建索引，ES 恢复 3 条种子商品；
- `run-tests.ps1` 三模块全绿；`health-check.ps1` 退出码 0（9200 健康 yellow 单节点）。

### 4. 本轮顺带修复的环境/测试漂移

- **MySQL 连接数持久化**：`SET PERSIST max_connections = 500` 写入 `performance_schema.persisted_variables`（重启生效；`my.ini` 因 Windows ACL 当前会话无法写，已留备份 `my.ini.bak-20261223`）；
- **ES 堆内存**：默认 8GB 挤爆 16GB 本机，已改用 `ES_JAVA_OPTS='-Xms1g -Xmx1g'`；
- **`run-tests.ps1` 对齐 M3 最小权限**：`mall-job-server` 由 `mall_server` 账号改为 `mall_job` + `MALL_DB_PASSWORD_JOB`（与 `start-all.ps1` 和 Nacos `mall-job-server.yaml` 一致）；`JobServerConsumerTest` 清理测试单改用 `mall_server` 账号 + `useSSL=true`（`mall_job` 仅 SELECT/INSERT，且 `mall_server` 要求 SSL），不扩大生产账号权限；显式注入 TLS truststore 变量。
