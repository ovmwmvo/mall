-- 【第6期 D1 · 秒杀预减库存 Lua 脚本】★ 你填三段逻辑
--
-- 这个脚本在 Redis 服务器端原子执行——从第一行到最后一行不会被其他请求打断。
-- 文件放在 resources 下，Java 端用 DefaultRedisScript 从 classpath 加载。
--
-- 输入约定（Java 端 execute 时传）：
--   KEYS[1] = 库存 key，如 "seckill:stock:1"
--   KEYS[2] = 已抢用户集合 key，如 "seckill:users:1"
--   ARGV[1] = 用户 id，如 "5"
--
-- 返回值约定（Java 端按 Long 接收）：
--    1 = 抢到（已扣库存、已记录用户）
--    0 = 已抢完（库存 <= 0）
--   -1 = 重复抢（该用户已抢过）
--
-- 提示（对照下面三段）：
--
--   ① 幂等检查：SISMEMBER 判断 ARGV[1] 在不在 KEYS[2] 集合里
--      if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then return -1 end
--
--   ② 库存检查：GET KEYS[1] 拿到库存字符串，tonumber 转数字
--      local stock = tonumber(redis.call('GET', KEYS[1]))
--      if not stock or stock <= 0 then return 0 end
--
--   ③ 原子扣减 + 标记：DECR 库存，SADD 把用户加入集合，return 1
--      redis.call('DECR', KEYS[1])
--      redis.call('SADD', KEYS[2], ARGV[1])
--      return 1
--
-- 注意：Lua 里 redis.call 是同步调用，脚本执行期间 Redis 不处理别的请求，
-- 所以"检查+扣减"天然原子——这就是它防超卖的原理。
-- 脚本要短，别做耗时操作（单线程执行，卡住会阻塞所有请求）。

-- TODO: 写三段逻辑
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
    return -1
end

local stock = tonumber(redis.call('GET', KEYS[1]))
if not stock or stock <= 0 then
    return 0
end

redis.call('DECR',KEYS[1])
redis.call('SADD',KEYS[2],ARGV[1])
return 1