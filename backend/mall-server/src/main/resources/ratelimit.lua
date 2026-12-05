-- 【第6期 D2 · 令牌桶限流 Lua 脚本】★ 你填核心逻辑
--
-- 输入约定：
--   KEYS[1] = 限流 key，如 "rate:seckill:1"（按商品限流）
--   ARGV[1] = 桶容量 capacity，如 "10"
--   ARGV[2] = 补充速率 rate（令牌/秒），如 "2"
--   ARGV[3] = 当前时间戳（毫秒）—— 由 Java 传入，保证脚本确定性
--
-- 返回：1 = 放行（取到令牌），0 = 限流（桶空）
--
-- Redis 存两个 key（用 Hash 存一个 key 的两个 field）：
--   HGET key "tokens"  -- 当前令牌数
--   HGET key "ts"      -- 上次补充令牌的时间戳（毫秒）
--
-- 算法步骤：
--   ① 读 tokens 和 ts；如果 key 不存在，初始化：tokens = capacity, ts = now
--   ② 算时间差 elapsed = (now - ts) / 1000 秒
--   ③ 补充令牌：tokens = min(capacity, tokens + elapsed * rate)
--   ④ 判断：tokens >= 1 则 tokens - 1 并 HMSET 写回，return 1；否则 return 0
--
-- 提示（Lua 语法）：
--   local tokens = tonumber(redis.call('HGET', KEYS[1], 'tokens') or '-1')
--   local last   = tonumber(redis.call('HGET', KEYS[1], 'ts') or '0')
--   local now    = tonumber(ARGV[3])
--   local cap    = tonumber(ARGV[1])
--   local rate   = tonumber(ARGV[2])
--
--   -- ① 初始化
--   if tokens < 0 then tokens = cap; last = now end
--
--   -- ② ③ 补充（math.min / math.floor 是 Lua 数学函数）
--   local elapsed = (now - last) / 1000
--   tokens = math.min(cap, tokens + elapsed * rate)
--
--   -- ④ 取令牌
--   if tokens >= 1 then
--       redis.call('HSET', KEYS[1], 'tokens', tokens - 1)
--       redis.call('HSET', KEYS[1], 'ts', now)
--       return 1
--   end
--   -- 桶空也要更新 ts 和 tokens（否则下次补算错）
--   redis.call('HSET', KEYS[1], 'tokens', tokens)
--   redis.call('HSET', KEYS[1], 'ts', now)
--   return 0
--
-- 关键点：为什么时间戳由 Java 传而不是脚本里用 redis.call('TIME')？
--   Redis 要求 Lua 脚本"确定性"（同样的输入永远同样的输出），
--   脚本内取系统时间会让主从复制结果不一致。外部传入是标准做法。
-- 脚本要短：只做 HGET/HSET 和算术，不遍历不阻塞。

-- TODO: 写令牌桶逻辑
local tokens = tonumber(redis.call('HGET', KEYS[1],'tokens') or '-1')
local last = tonumber(redis.call('HGET', KEYS[1],'ts') or '0')
local now = tonumber(ARGV[3])
local cap = tonumber(ARGV[1])
local rate = tonumber(ARGV[2])

if tokens < 0 then tokens = cap; last = now end

local elapsed = (now - last)/1000
tokens = math.min(cap, tokens+elapsed*rate)

if tokens >= 1 then
    redis.call('HSET', KEYS[1], "tokens", tokens - 1)
    redis.call('HSET', KEYS[1], 'ts', now)
    return 1
end

redis.call("HSET", KEYS[1], 'tokens', tokens)
redis.call('HSET', KEYS[1], 'ts', now)
return 0
