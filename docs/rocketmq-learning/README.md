# RocketMQ 学习分支（learn/rocketmq-demo）

> 这是**独立学习沙盒**，不在 `backend/pom.xml` 的 `<modules>` 里，也不改任何业务代码。
> main 上的 §1~§10 全功能验收、CI 四项闸门（OWASP / OSV / npm audit）完全不受影响。
> 玩法：你写代码，我给提示、看实现、做代码审查，不直接代写练习答案。

## 1. 为什么先学原生 client，而不是 Spring Boot starter

本项目已经用 `rocketmq-spring-boot-starter 2.3.5` 的依赖在 `~/.m2` 里，但建议**先写原生 `rocketmq-client 5.3.1`**：

- RocketMQ 的核心概念（NameServer / Broker / Topic / Tag / ConsumerGroup / 位点 / 重试队列 / 事务半消息）被 starter 的注解藏起来了，先学原生 API 更容易看懂「消息到底去了哪」；
- `~/.m2` 里连 `rocketmq-client-5.3.1-sources.jar` 都有，遇到不懂直接点进源码看；
- 看懂之后再套 Spring 封装，就是一层薄薄的依赖注入，10 分钟能迁移。

## 2. 与本项目 Redis Stream 的逐项对照

| 概念 | 本项目（Redis Stream） | RocketMQ |
|---|---|---|
| 队列标识 | `seckill:order:stream` / `goods:index:stream` | Topic（如 `SeckillOrderTopic`） |
| 消息子类型 | `fields.put("op", "UPSERT/DELETE/REBUILD")` | Tag |
| 消费组 | `seckill-order-group` / `goods-index-group` | ConsumerGroup（同组竞争消费，异组各收全量） |
| 确认消费 | `XACK`；失败留 Pending | `CONSUME_SUCCESS`；失败进 `%RETRY%` 重试队列，超限进 `%DLQ%` |
| 积压存储 | Redis 内存 + AOF，长期堆积吃内存 | Broker CommitLog 磁盘顺序写，按天清理 |
| 事务能力 | 无（靠 Lua 预减 + 60s 对账 + 120s 补偿兜底） | 事务消息（半消息 + 本地事务 + 回查） |
| 延迟消息 | 需自己用 ZSet 轮询 | 原生定时/延迟消息 |
| 部署成本 | 复用已有 Redis | 额外 NameServer + Broker 两进程 |

## 3. 环境准备

```powershell
# 1. 启动本机单机 NameServer(9876) + Broker(10911)，首次加 -Download（约 120MB）
powershell -ExecutionPolicy Bypass -File docs/rocketmq-learning/start-broker.ps1 -Download

# 2. 编译并跑样板（普通消息生产 → 消费）
cd docs/rocketmq-learning
mvn -q compile
mvn -q exec:java -Dexec.mainClass=com.mallpro.rocketmq.HelloRocketMq
```

停止：`mqshutdown.cmd namesrv` / `mqshutdown.cmd broker`（在 `D:\rocketmq-5.3.1\bin` 下），
或按端口 `9876 / 10911` 找到 PID 结束。

## 4. 练习清单（自己写，我 review）

### 练习 1 · 消费失败与重试 / 死信
- **目标**：在 `HelloRocketMq.java` 基础上，让消费端对特定消息（比如 body 含 `bad`）抛异常，观察重试与死信。
- **提示**：`ConsumeConcurrentlyStatus.RECONSUME_LATER`；默认重试 16 次、间隔递增；看 `%RETRY%hello-consumer-group` 与 `%DLQ%hello-consumer-group` 两个 Topic；`DefaultMQPushConsumer.setMaxReconsumeTimes(3)` 可缩短实验时间。
- **验收**：能说出「为什么不能在消费端无限重试」，以及死信队列需要谁来兜底。

### 练习 2 · 延迟消息（订单超时关闭）
- **目标**：模拟「下单后 10 秒未支付自动关单」，对照本项目尚未实现的 `OrderTimeoutJob`。
- **提示**：`Message.setDelayTimeLevel(...)`（5.x 也支持 `setDelayTimeSec` / `setDelayTimeMs`）；RocketMQ 5.x 的定时消息精度与 4.x 的固定 18 个延迟级别不同，先查 `Message` 源码确认你用的 5.3.1 支持哪种。
- **验收**：消息发出后不是立即收到，而是约 10 秒后到达；解释「延迟消息与定时轮询扫描 DB」各自的适用边界。

### 练习 3 · 事务消息（重点，对照秒杀链路）
- **目标**：用事务消息重写「秒杀下单」的消息可靠性部分，对照本项目 `SeckillCmd` + `SeckillMqProducer` + `SeckillCompensateService`。
- **提示**：
  - `TransactionMQProducer` + `sendMessageInTransaction(msg, localExecutable, arg)`；
  - 实现 `TransactionListener` 的两个方法：`executeLocalTransaction`（半消息发出后执行本地事务，返回 `COMMIT / ROLLBACK / UNKNOWN`）与 `checkLocalTransaction`（Broker 回查本地事务状态）；
  - 思考：把「Lua 预减库存 + 消息落库 + 对账补偿」换成「事务消息 + 本地建单」后，哪些环节可以删、哪些仍然必须保留（例如防超卖的库存原子性）？
- **验收**：模拟 `UNKNOWN` 触发回查；写一段 200 字对照说明：事务消息能不能替代 Redis Lua 预减？为什么？

## 5. 什么时候才把学习成果带回 main

只有在出现真实需求时才迁回（见主分支决策结论）：
- 消息留存天数 / 多消费者组独立回放 / 海量堆积 / 跨语言消费 / DLQ 与消息轨迹；
- 或者你系统学完 RocketMQ 后，主动想拿它做简历里的真实 MQ 模块——届时**只迁 `seckill:order:stream` 一条**，
  `goods:index:stream` 继续留 Redis Stream，并完整回归 §6 秒杀验收。

## 6. 分支纪律

- 所有改动只落在本目录，不碰 `backend/`、`frontend-*/`、`.github/workflows/`；
- 需要回 main 时只摘取文档或独立 demo，不把 RocketMQ 依赖带进主 reactor。
