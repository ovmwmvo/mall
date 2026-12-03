"""第6期 D3 秒杀压测：异步落库版。

200 个不同用户抢 100 件库存，验证：
  1. 不超卖：Redis 库存 = 100 - 成功数
  2. 不少卖：Lua 预减成功数（成功请求数）= 最终落库订单数
  3. 不重复：seckill_key 无重复订单
  4. Pending=0：消费端全部 ACK，消息没有卡住

用法（先启动后端，建议关掉限流干扰）：
  java -jar target/mall-pro-learn-backend-0.0.1.jar \\
       --mall.seckill.rate.capacity=1000 --mall.seckill.rate.per-second=1000.0
  python backend/seckill_stress_test.py
"""
import jwt
import time
import json
import subprocess
import urllib.request
import urllib.parse
import concurrent.futures
from collections import Counter

SECRET = "mall-pro-learn-secret-key-for-jwt-token-must-be-at-least-32-chars"
BASE = "http://localhost:8089/app"
REDIS_CLI = r"D:/radis/Redis-8.10.0-Windows-x64-cygwin-with-Service/redis-cli.exe"
MYSQL = "mysql"
SPU_ID = 1
TOTAL_STOCK = 100
N = 200
SECKILL_KEY_SQL = r"^1_[0-9]+$"   # 本脚本生成的 seckillKey 形如 1_1 ... 1_200


def make_token(uid):
    now = int(time.time())
    claims = {
        "userId": uid, "tenantId": 0, "username": f"u{uid}",
        "permissions": [], "roles": ["normal_user"],
        "iat": now, "exp": now + 86400,
    }
    return jwt.encode(claims, SECRET, algorithm="HS256")


def call(cmd):
    """执行外部命令并取 stdout（MySQL 的密码告警走 stderr，直接丢弃）。"""
    return subprocess.run(cmd, stdout=subprocess.PIPE, text=True,
                          stderr=subprocess.DEVNULL, shell=True).stdout.strip()


def redis(*args):
    return call(f'"{REDIS_CLI}" ' + " ".join(str(a) for a in args))


def sql(query):
    return call(f'{MYSQL} -uroot -p123456 -D mall_pro_learn -N -B -e "{query}"')


def prepare():
    """清空上一轮残留，重新预热库存。"""
    redis("DEL", f"seckill:users:{SPU_ID}")
    # XTRIM 只删消息、不删消费组；直接 DEL stream 会把 group 一起删掉
    redis("XTRIM", "seckill:order:stream", "MAXLEN", "0")
    sql(f"DELETE FROM trade_order WHERE seckill_key REGEXP '{SECKILL_KEY_SQL}'")
    token = make_token(900001)
    req = urllib.request.Request(
        f"{BASE}/seckill:warmUp?spuId={SPU_ID}",
        headers={"Authorization": f"Bearer {token}"})
    with urllib.request.urlopen(req, timeout=10) as r:
        body = json.loads(r.read().decode())
    assert body.get("code") == 200, f"预热失败：{body}"
    print(f"准备完成：库存预热 {TOTAL_STOCK}，历史消息/订单已清理")


def grab(uid):
    token = make_token(uid)
    data = urllib.parse.urlencode({"spuId": SPU_ID}).encode()
    req = urllib.request.Request(
        f"{BASE}/seckill:do", data=data,
        headers={"Authorization": f"Bearer {token}",
                 "Content-Type": "application/x-www-form-urlencoded"})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            body = json.loads(r.read().decode())
            # 坑：业务失败也是 HTTP 200，必须看 body.code
            if body.get("code") == 200:
                return "OK", ""
            return "FAIL", body.get("msg", "")[:30]
    except urllib.error.HTTPError as e:
        return "ERR", str(e)[:60]
    except Exception as e:
        return "ERR", str(e)[:60]


def wait_orders(expected, timeout=30):
    """异步建单需要时间，轮询到订单数达标或超时。"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        row = sql(f"SELECT COUNT(*) FROM trade_order WHERE seckill_key REGEXP '{SECKILL_KEY_SQL}'")
        count = int(row or 0)
        if count >= expected:
            return count
        time.sleep(0.5)
    return int(sql(f"SELECT COUNT(*) FROM trade_order WHERE seckill_key REGEXP '{SECKILL_KEY_SQL}'") or 0)


if __name__ == "__main__":
    prepare()
    t0 = time.time()
    with concurrent.futures.ThreadPoolExecutor(max_workers=50) as pool:
        results = list(pool.map(grab, range(1, N + 1)))
    elapsed = time.time() - t0

    ok = sum(1 for s, _ in results if s == "OK")
    fail = sum(1 for s, _ in results if s == "FAIL")
    err = sum(1 for s, _ in results if s == "ERR")
    print(f"总请求 {N} | 成功(预减) {ok} | 失败(业务) {fail} | 错误 {err} | 耗时 {elapsed:.2f}s")
    print("失败原因:", Counter(m for s, m in results if s == "FAIL").most_common(3))
    if err:
        print("错误样例:", [m for s, m in results if s == "ERR"][:3])

    # 异步落库：等消费端把订单写完再交叉核对
    orders = wait_orders(ok)
    stock = redis("GET", f"seckill:stock:{SPU_ID}") or "0"
    users = redis("SCARD", f"seckill:users:{SPU_ID}") or "0"
    pending_line = redis("XPENDING", "seckill:order:stream", "seckill-order-group")
    pending = pending_line.splitlines()[0] if pending_line else "0"
    distinct = sql(f"SELECT COUNT(DISTINCT seckill_key) FROM trade_order "
                   f"WHERE seckill_key REGEXP '{SECKILL_KEY_SQL}'") or "0"
    bad = sql(f"SELECT COUNT(*) FROM trade_order WHERE seckill_key REGEXP '{SECKILL_KEY_SQL}' "
              f"AND (state <> '1000' OR total_amount <> 199.00)") or "0"
    print(f"Redis 库存 {stock} | 已抢用户 {users} | 数据库订单 {orders} | "
          f"Pending {pending} | 重复键 {int(orders) - int(distinct)} | 字段异常 {bad}")

    checks = {
        "请求数守恒": ok + fail + err == N,
        "不超卖": int(stock) == TOTAL_STOCK - ok,
        "不少卖(预减数=订单数)": orders == ok,
        "幂等集合一致": int(users) == ok,
        "订单无重复": int(distinct) == orders,
        "消息全部确认": int(pending) == 0,
        "订单字段正确": int(bad) == 0,
    }
    for name, passed in checks.items():
        print(f"  [{'PASS' if passed else 'FAIL'}] {name}")
    raise SystemExit(0 if all(checks.values()) else 1)
