-- 【第6期 D3 · 发送失败回补】
--
-- 场景：Lua 已经原子预减了库存、把用户写进了幂等 Set，
--       但 Java 往 Redis Stream 发消息时失败（Redis 抖动/超时）。
--       如果不处理，库存扣了却没有订单也没人再抢 —— 少卖。
--
-- 回补要做两件事，且必须原子（否则补偿到一半又失败，状态更难修）：
--   KEYS[1] = 库存 key，INCR 把扣掉的库存还回去
--   KEYS[2] = 已抢用户集合，SREM 把用户移出去，允许他重试
--
-- ARGV[1] = userId
--
-- 注意：这里不检查"是否已经发消息成功"，补偿本身也不是绝对安全的。
-- 真正的兜底是 D4 对账：定时核对 Redis 库存与数据库订单并修复不一致。
local stockKey = KEYS[1]
local usersKey = KEYS[2]
local userId = ARGV[1]

redis.call('INCR', stockKey)
redis.call('SREM', usersKey, userId)
return 1
