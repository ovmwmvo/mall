-- 【第6期 D2 · 令牌桶限流 Lua 脚本】
--
-- 输入约定：
--   KEYS[1] = 限流 key，如 "rate:seckill:1"（按商品限流）或 "rate:user:1:goods:list"（按用户+命令限流）
--   ARGV[1] = 桶容量 capacity，如 "10"
--   ARGV[2] = 补充速率 rate（令牌/秒），如 "2"
--   ARGV[3] = 当前时间戳（毫秒）—— 由 Java 传入，保证脚本确定性
--   ARGV[4] = 桶空闲 TTL（秒，可选，缺省 3600）—— 2026-12-23 补，防冷 key 常驻 Redis
--
-- 返回：1 = 放行（取到令牌），0 = 限流（桶空）
--
-- Redis 存一个 Hash：{ tokens: 当前令牌数, ts: 上次补充毫秒时间戳 }
-- 补桶、封顶、扣令牌、设 TTL 全部在 Lua 内原子完成，多实例并发不会超额放行。
-- 时间戳由 Java 传入而非 redis.call('TIME')：Lua 确定性要求，主从复制结果一致。

local key   = KEYS[1]
local cap   = tonumber(ARGV[1])
local rate  = tonumber(ARGV[2])
local now   = tonumber(ARGV[3])
local ttl   = tonumber(ARGV[4]) or 3600

local tokens = tonumber(redis.call('HGET', key, 'tokens') or '-1')
local last   = tonumber(redis.call('HGET', key, 'ts') or '0')

-- ① 初始化
if tokens < 0 then
    tokens = cap
    last = now
end

-- ② ③ 按经过时间补桶并封顶
local elapsed = (now - last) / 1000
tokens = math.min(cap, tokens + elapsed * rate)

-- ④ 取令牌；桶空也写回 tokens/ts 并续 TTL，保证下次补桶计算正确
local allowed = 0
if tokens >= 1 then
    tokens = tokens - 1
    allowed = 1
end
redis.call('HSET', key, 'tokens', tokens, 'ts', now)
redis.call('EXPIRE', key, ttl)
return allowed
