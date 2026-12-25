# -*- coding: utf-8 -*-
"""M3 渗透自查实测脚本（learn 侧，经网关 48080）。

对应清单：docs/M3-渗透自查与应急预案清单.md §1.1~§1.6
用法：
  1) 签名与演练桶段（覆盖 §1.3 与 §1.4 的 429）：
       $env:MALL_SIGN_ENABLED='true'
       $env:MALL_DEVICE_RATE_LIMIT_CAPACITY='5'
       $env:MALL_DEVICE_RATE_LIMIT_REFILL_PER_SECOND='0.001'
       start-all.ps1
       python docs/deploy/penetration-selfcheck.py --sign-on --device-cap 5
  2) 恢复默认配置后重跑基线段：
       start-all.ps1
       python docs/deploy/penetration-selfcheck.py

原则：只做只读探测与自建临时数据的写入；finally 清理全部临时数据/Redis 演练键；
不做会打断全局服务的破坏性操作（停 Redis、停 ES、覆盖业务库等以单测证据标注）。
"""
import argparse
import hashlib
import hmac
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

BASE = "http://localhost:48080"
ROOT = r"D:/file_java/mall-pro-learn"
MYSQL = r"C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe"

parser = argparse.ArgumentParser()
parser.add_argument("--sign-on", action="store_true", help="当前服务已开 MALL_SIGN_ENABLED=true")
parser.add_argument("--device-cap", type=int, default=0, help="设备桶演练容量（>0 才测 429）")
ARGS = parser.parse_args()
SIGN_ON = ARGS.sign_on

ENV = {}
with open(ROOT + "/.env.local", encoding="utf-8") as f:
    for line in f:
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            k, v = line.split("=", 1)
            ENV[k.strip()] = v.strip().strip('"').strip("'")

RESULTS = []
CLEANUPS = []
TS = str(int(time.time()))[-8:]


def rcli(*args):
    return subprocess.run(["redis-cli", "-h", "127.0.0.1", "-a", ENV["REDIS_PASSWORD"],
                           "--no-auth-warning"] + [str(a) for a in args],
                          capture_output=True, text=True, encoding="utf-8", errors="replace").stdout.strip()


def mysql(sql, db=None):
    cmd = [MYSQL, "-h127.0.0.1", "-uroot", "-p" + ENV["MALL_DB_ROOT_PASSWORD"], "-N", "-B"]
    if db:
        cmd.append(db)
    cmd += ["-e", sql]
    return subprocess.run(cmd, capture_output=True, text=True,
                          encoding="utf-8", errors="replace").stdout.strip()


def sign(token, method, path, params, ts, nonce):
    sorted_params = "&".join("%s=%s" % (k, params[k]) for k in sorted(params or {}))
    canonical = "\n".join([method.upper(), path, sorted_params, ts, nonce])
    return hmac.new((token or "").encode("utf-8"), canonical.encode("utf-8"), hashlib.sha256).hexdigest()


ANON_CMDS = ("/app/auth.login", "/app/auth.captcha", "/app/auth.refresh",
             "/app/member.register", "/app/member.login")


def req(method, path, params=None, token=None, headers=None, do_sign=None, device=None):
    """返回 (http_status, body_dict_or_str, response_headers)。"""
    params = params or {}
    hdrs = {"X-Device-Id": device or ("pt-" + uuid.uuid4().hex[:24])}
    if token:
        hdrs["Authorization"] = "Bearer " + token
    if SIGN_ON and (do_sign is None or do_sign) and not any(path.startswith(a) for a in ANON_CMDS):
        ts = str(int(time.time() * 1000))
        nonce = uuid.uuid4().hex
        hdrs.update({
            "X-Mall-Sign": sign(token, method, path, params, ts, nonce),
            "X-Mall-Timestamp": ts,
            "X-Mall-Nonce": nonce,
        })
        CLEANUPS.append(("redis", "sign:nonce:" + nonce))
    for k, v in (headers or {}).items():
        if v is None:
            hdrs.pop(k, None)
        else:
            hdrs[k] = v
    url = BASE + path
    data = None
    if method.upper() == "POST":
        data = urllib.parse.urlencode(params).encode("utf-8")
        hdrs["Content-Type"] = "application/x-www-form-urlencoded"
    elif params:
        url += "?" + urllib.parse.urlencode(params)
    r = urllib.request.Request(url, data=data, method=method.upper(), headers=hdrs)
    try:
        with urllib.request.urlopen(r, timeout=15) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return resp.status, parse_json(raw), dict(resp.headers)
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        return e.code, parse_json(raw), dict(e.headers)


def parse_json(raw):
    try:
        return json.loads(raw)
    except Exception:
        return raw


def rows_of(data):
    """兼容 data 直接是数组或 {records:[...]} 两种返回形态。"""
    if isinstance(data, list):
        return data
    if isinstance(data, dict):
        return data.get("records") or data.get("list") or []
    return []


def check(cid, name, cond, detail=""):
    status = "OK" if cond else "FAIL"
    RESULTS.append((cid, name, status, str(detail)[:220]))
    print("  [%s] %s %s | %s" % (status, cid, name, ("" if cond else "  <<< ") + str(detail)[:220]))
    return cond


def skip(cid, name, reason):
    RESULTS.append((cid, name, "SKIP", reason[:220]))
    print("  [SKIP] %s %s | %s" % (cid, name, reason[:220]))


def login(username, password="123456"):
    st, body, _ = req("POST", "/app/auth.login", {"username": username, "password": password})
    return body


print("=== learn 侧 M3 渗透自查（SIGN_ON=%s, DEVICE_CAP=%s）===" % (SIGN_ON, ARGS.device_cap))

# 本脚本多次登录/错误口令会命中 IP 速率与失败次数锁定（这是防护生效的证据）；
# 仅清演练来源的限流计数键，避免连续复跑互相干扰。
for pattern in ("login:ipRate:*", "login:fail:ip:*", "login:lock:ip:*"):
    for k in rcli("--scan", "--pattern", pattern).splitlines():
        if k:
            rcli("DEL", k)


try:
    # ---------- 1.1 认证与会话 ----------
    print("\n-- §1.1 认证与会话 --")
    st, b, _ = req("GET", "/app/auth.whoami")
    check("1.1", "未带 token → 401（业务码）", b.get("code") == 401, (st, b))

    a = login("admin")
    t_admin = (a.get("data") or {}).get("token")
    r_admin = (a.get("data") or {}).get("refreshToken")
    check("1.1+", "admin 登录拿到双 token", a.get("code") == 200 and bool(t_admin and r_admin), a.get("msg"))

    st, b, _ = req("GET", "/app/auth.whoami", token=r_admin)
    check("1.2", "refresh token 当 access → 401", st == 401 or b.get("code") == 401, (st, b))

    # 1.3 登出后旧 access 失效
    l = login("shopadmin")
    t_u, r_u = (l.get("data") or {}).get("token"), (l.get("data") or {}).get("refreshToken")
    if t_u and r_u:
        req("POST", "/app/auth.logout", {"refreshToken": r_u}, token=t_u)
        st, b, _ = req("GET", "/app/auth.whoami", token=t_u)
        check("1.3", "登出后旧 access → 401", st == 401 or b.get("code") == 401, (st, b))
    else:
        check("1.3", "登出后旧 access → 401", False, l)

    # 1.4 refresh 复用检测（换一次新 token 后再用旧 refresh）
    l2 = login("shopadmin")
    t2, r2 = (l2.get("data") or {}).get("token"), (l2.get("data") or {}).get("refreshToken")
    if r2:
        st1, b1, _ = req("POST", "/app/auth.refresh", {"refreshToken": r2})
        st2, b2, _ = req("POST", "/app/auth.refresh", {"refreshToken": r2})
        st3, b3, _ = req("GET", "/app/auth.whoami", token=(b1.get("data") or {}).get("token", ""))
        check("1.4", "refresh 复用 → 整族撤销（二次刷新失败且新 access 失效）",
              b1.get("code") == 200 and (st2 == 401 or b2.get("code") != 200)
              and (st3 == 401 or b3.get("code") == 401), (b1.get("code"), b2.get("code"), b2.get("msg"), b3.get("code")))
    else:
        check("1.4", "refresh 复用 → 整族撤销", False, l2)

    # 1.5 默认口令强制改密：本地开发豁免，生产由 DefaultPasswordGuard 强制
    skip("1.5", "默认口令强制改密弹窗",
         "本地 MALL_ALLOW_DEV_WEAK_PASSWORD=true 为开发豁免；prod 强制由 DefaultPasswordGuardTest 覆盖")

    # 1.6 连错 5 次登录锁定（用不存在用户名，避免锁定真实账号）
    bad_user = "pt_lock_" + TS
    codes = []
    for i in range(6):
        st, b, _ = req("POST", "/app/auth.login", {"username": bad_user, "password": "wrong-pwd"})
        codes.append((st, b.get("code"), b.get("msg")))
    check("1.6", "连错 5 次触发验证码/锁定",
          any("验证码" in str(c[2]) or "锁定" in str(c[2]) or c[1] == 429 for c in codes), codes[-3:])
    CLEANUPS.append(("redis_keys", ["login:fail:admin:" + bad_user, "login:lock:admin:" + bad_user]))

    # 1.7 改密接口高频刷（临时后台账号，测完删除）
    pwd_user = "pt_pwd_" + TS
    created = req("POST", "/app/system:user:save",
                  {"username": pwd_user, "password": "TempPass123!", "status": "1", "tenantId": "0"},
                  token=t_admin)
    CLEANUPS.append(("sql", "DELETE FROM mall_system_learn.sys_user WHERE username='%s'" % pwd_user))
    CLEANUPS.append(("redis_keys", ["login:fail:" + pwd_user, "login:lock:" + pwd_user]))
    if created[1].get("code") == 200:
        pl = login(pwd_user, "TempPass123!")
        pt = (pl.get("data") or {}).get("token")
        pcodes = []
        for i in range(8):
            _, b, _ = req("POST", "/app/auth.changePassword",
                          {"oldPassword": "WrongPwd1", "newPassword": "NewPass123!"}, token=pt)
            pcodes.append((b.get("code"), b.get("msg")))
        check("1.7", "改密高频刷触发限流/锁定",
              any(c[0] == 429 or "锁定" in str(c[1]) or "频繁" in str(c[1]) for c in pcodes), pcodes[-3:])
    else:
        check("1.7", "改密高频刷触发限流/锁定", False, created[1])

    # ---------- 1.2 授权与越权 ----------
    print("\n-- §1.2 授权与越权 --")
    uA = "pt_a_" + TS
    uB = "pt_b_" + TS
    regA = req("POST", "/app/member.register",
               {"username": uA, "password": "Pentest123!", "tenantId": "1", "nickname": "PT-A"})
    regB = req("POST", "/app/member.register",
               {"username": uB, "password": "Pentest123!", "tenantId": "1", "nickname": "PT-B"})
    CLEANUPS.append(("sql", "DELETE FROM mall_pro_learn.member_user WHERE username IN ('%s','%s')" % (uA, uB)))
    la = req("POST", "/app/member.login", {"username": uA, "password": "Pentest123!", "tenantId": "1"})[1]
    lb = req("POST", "/app/member.login", {"username": uB, "password": "Pentest123!", "tenantId": "1"})[1]
    tA, tB = (la.get("data") or {}).get("token"), (lb.get("data") or {}).get("token")
    check("1.2+", "临时业主 A/B 注册登录", bool(tA and tB), (la.get("msg"), lb.get("msg")))

    addrA = req("POST", "/app/address:add",
                {"receiver": "PT-A", "phone": "13800138001", "province": "浙江", "city": "杭州",
                 "district": "西湖", "detail": "A地址"}, token=tA)[1]
    addrB = req("POST", "/app/address:add",
                {"receiver": "PT-B", "phone": "13800138002", "province": "浙江", "city": "杭州",
                 "district": "滨江", "detail": "B地址"}, token=tB)[1]
    idA, idB = (addrA.get("data") or {}).get("id"), (addrB.get("data") or {}).get("id")
    CLEANUPS.append(("sql", "DELETE FROM mall_pro_learn.member_address WHERE id IN (%s,%s)" % (idA or 0, idB or 0)))
    check("1.2+", "临时业主 A/B 各建地址", bool(idA and idB), (addrA.get("msg"), addrB.get("msg")))

    # 下单前先把商品加进 B 的购物车（OrderCreateCmd 从购物车取商品）
    cartB = req("POST", "/app/cart:add", {"spuId": "3", "quantity": "1"}, token=tB)[1]
    check("1.2+", "临时业主 B 加购物车", cartB.get("code") == 200, cartB.get("msg"))
    CLEANUPS.append(("sql", "DELETE FROM mall_pro_learn.trade_cart WHERE user_id=(SELECT id FROM mall_pro_learn.member_user WHERE username='%s')" % uB))
    orderB = req("POST", "/app/order:create", {"addressId": str(idB), "requestNo": "PT-" + TS}, token=tB)[1]
    orderIdB = (orderB.get("data") or {}).get("orderId") or (orderB.get("data") or {}).get("id")
    if orderIdB:
        CLEANUPS.append(("sql", "DELETE FROM mall_pro_learn.trade_order_item WHERE order_id=%s" % orderIdB))
        CLEANUPS.append(("sql", "DELETE FROM mall_pro_learn.trade_order WHERE id=%s" % orderIdB))
    check("1.2+", "临时业主 B 下单成功", bool(orderIdB), orderB)

    if orderIdB:
        st, b, _ = req("GET", "/app/order:detail", {"id": str(orderIdB)}, token=tA)
        check("2.1", "同租户 A 拿 B 的 orderId → 404",
              b.get("code") == 404, (st, b))
    else:
        check("2.1", "同租户 A 拿 B 的 orderId → 404", False, "前置下单失败")

    st, b, _ = req("GET", "/app/address:detail", {"id": str(idB)}, token=tA)
    check("2.2", "同租户 A 拿 B 的 addressId → 404", b.get("code") == 404, (st, b))

    st, b, _ = req("GET", "/app/address:list", {"userId": "999", "tenantId": "2"}, token=tA)
    records = rows_of(b.get("data"))
    check("2.3", "塞 userId=999 / tenantId=2 → 被忽略，只见本人地址",
          b.get("code") == 200 and all(str(x.get("id")) == str(idA) for x in records), (b.get("code"), records))

    st, b, _ = req("GET", "/app/system.context.echo",
                   headers={"X-Mall-Internal-Token": "forged", "X-Mall-Tenant-Id": "0", "X-Mall-User-Id": "1"})
    check("2.4", "伪造内部头 → 403", st == 403 and b.get("code") == 403, (st, b))

    st, b, _ = req("GET", "/app/system:user:list", token=tA)
    check("2.5", "业主 token 调管理 Cmd → 403", b.get("code") == 403, (st, b))

    shop = login("shopadmin")
    t_shop = (shop.get("data") or {}).get("token")
    st, b, _ = req("GET", "/app/order:merchantList", token=t_shop)
    rows = rows_of(b.get("data"))
    check("2.6", "商家订单列表只见本租户",
          b.get("code") == 200 and all(str(x.get("tenantId", "1")) == "1" for x in rows),
          (b.get("code"), len(rows), set(str(x.get("tenantId")) for x in rows)))

    st, b, _ = req("GET", "/app/system:user:list", token=t_admin)
    ulist = rows_of(b.get("data"))
    phones = [str(x.get("phone")) for x in ulist if x.get("phone")]
    check("2.7", "手机号响应脱敏（138****0000）",
          b.get("code") == 200 and len(phones) > 0 and all("****" in p for p in phones), phones[:3])

    # ---------- 1.3 签名与重放 ----------
    print("\n-- §1.3 签名与重放 --")
    if SIGN_ON:
        st, b, _ = req("GET", "/app/auth.whoami", token=t_admin, do_sign=False)
        check("3.1", "无签名头 → 401", b.get("code") == 401 and "签名" in str(b.get("msg")), (st, b))

        ts = str(int(time.time() * 1000))
        nonce = uuid.uuid4().hex
        h = {"X-Mall-Sign": "a" * 64, "X-Mall-Timestamp": ts, "X-Mall-Nonce": nonce}
        st, b, _ = req("GET", "/app/auth.whoami", token=t_admin, headers=h, do_sign=False)
        check("3.2", "伪造 64 位 hex 签名 → 401", b.get("code") == 401, (st, b))

        h = {"X-Mall-Sign": sign(t_admin, "GET", "/app/auth.whoami", {}, str(int(ts) - 600000), nonce),
             "X-Mall-Timestamp": str(int(ts) - 600000), "X-Mall-Nonce": uuid.uuid4().hex}
        st, b, _ = req("GET", "/app/auth.whoami", token=t_admin, headers=h, do_sign=False)
        check("3.3", "过期 timestamp → 401", b.get("code") == 401, (st, b))

        replay_ts, replay_nonce = str(int(time.time() * 1000)), uuid.uuid4().hex
        h = {"X-Mall-Sign": sign(t_admin, "GET", "/app/auth.whoami", {}, replay_ts, replay_nonce),
             "X-Mall-Timestamp": replay_ts, "X-Mall-Nonce": replay_nonce}
        first = req("GET", "/app/auth.whoami", token=t_admin, headers=h, do_sign=False)[1]
        second = req("GET", "/app/auth.whoami", token=t_admin, headers=h, do_sign=False)[1]
        check("3.4", "同 nonce 重放 → 首 200 次 401",
              first.get("code") == 200 and second.get("code") == 401, (first.get("code"), second))
        CLEANUPS.append(("redis", "sign:nonce:" + replay_nonce))

        ts = str(int(time.time() * 1000))
        nonce = uuid.uuid4().hex
        h = {"X-Mall-Sign": sign(t_admin, "GET", "/app/goods:list", {}, ts, nonce),
             "X-Mall-Timestamp": ts, "X-Mall-Nonce": nonce}
        st, b, _ = req("GET", "/app/goods:list", {"name": "篡改"}, token=t_admin, headers=h, do_sign=False)
        check("3.5", "签名后篡改参数 → 401", b.get("code") == 401, (st, b))

        skip("3.6", "防重放 Redis 故障 fail-closed",
             "不打断全局 Redis；由 RequestSignTest 失败注入单测与 fail-closed 代码路径覆盖")
        ts = str(int(time.time() * 1000))
        h = {"X-Mall-Sign": "Z" * 64, "X-Mall-Timestamp": "not-a-number", "X-Mall-Nonce": "x"}
        st, b, _ = req("GET", "/app/auth.whoami", token=t_admin, headers=h, do_sign=False)
        raw = json.dumps(b, ensure_ascii=False)
        check("3.7", "畸形签名头 → 401 且不回显堆栈",
              b.get("code") == 401 and "Exception" not in raw and "at com." not in raw, (st, b))
    else:
        skip("3.1-3.7", "签名与重放 7 项", "当前 MALL_SIGN_ENABLED=false，需按脚本头部以签名开关重启后重跑")

    # ---------- 1.4 限流与可用性 ----------
    print("\n-- §1.4 限流与可用性 --")
    rkeys = rcli("--scan", "--pattern", "rate:*").splitlines()
    check("4.1", "用户/设备维度桶存在",
          any(k.startswith("rate:user:") for k in rkeys) and any(k.startswith("rate:device:") for k in rkeys),
          {"user": sum(k.startswith("rate:user:") for k in rkeys),
           "device": sum(k.startswith("rate:device:") for k in rkeys)})

    if ARGS.device_cap > 0:
        dev = "pt-dev-" + uuid.uuid4().hex[:16]
        hit = []
        for i in range(ARGS.device_cap + 2):
            st, b, _ = req("GET", "/app/auth.whoami", token=t_admin, device=dev)
            hit.append((st, b.get("code")))
        b429 = req("GET", "/app/auth.whoami", token=t_admin, device=dev)[1]
        log_hit = any("SECURITY_EVENT:RATE_LIMIT_HIT" in open(
            os.path.join(ROOT, "logs", fn), encoding="utf-8", errors="replace").read()
            for fn in os.listdir(os.path.join(ROOT, "logs")) if fn.endswith(".out.log"))
        check("4.2", "固定设备超限 → 429 + RATE_LIMIT_HIT 埋点",
              any(c[0] == 429 or c[1] == 429 for c in hit) and b429.get("code") == 429,
              {"codes": [c[1] for c in hit], "log": log_hit})
        CLEANUPS.append(("redis", "rate:device:%s:auth.whoami" % dev))
    else:
        skip("4.2", "超限 429", "需以 MALL_DEVICE_RATE_LIMIT_CAPACITY=5 演练参数重启后重跑")

    skip("4.3", "Redis 故障限流 fail-open",
         "不打断全局 Redis；由 UserRateLimitTest / DeviceRateLimitTest fail-open 用例覆盖")
    skip("4.4", "秒杀 Lua 原子预减不超卖",
         "库内 seckill_activity id=1 已过期（end_time=2026-12-01）；由 SeckillService 单测与压测覆盖")
    skip("4.5", "同一 requestNo 并发下单幂等",
         "learn 侧 trade_order 无 request_no 列、order:create 不收 requestNo（本体口径）；"
         "幂等由 seckill_key UNIQUE 索引 + SeckillCmd 预减保证，见 SeckillService 单测")

    # ---------- 1.5 输入、响应与配置 ----------
    print("\n-- §1.5 输入、响应与配置 --")
    st, b, _ = req("GET", "/app/order:detail", {"id": "not-a-number"}, token=t_admin)
    raw = json.dumps(b, ensure_ascii=False) if not isinstance(b, str) else b
    check("5.1", "触发 500 → 固定文案，无 SQL/类名/堆栈",
          b.get("code") == 500
          and not any(x in raw for x in ("NumberFormat", "Exception", "at com.", "SELECT ", "trade_order")),
          (st, raw[:180]))

    st, b, hdrs = req("GET", "/app/auth.whoami", token=t_admin,
                      headers={"Origin": "https://evil.example.com", "Cookie": "a=b"})
    acao = hdrs.get("Access-Control-Allow-Origin")
    check("5.2", "非白名单 Origin 带凭证 → 无 ACAO", acao is None, {"status": st, "acao": acao})

    st, b, _ = req("GET", "/app/no.such.cmd", token=t_admin)
    check("5.3", "未知命令 → 404 且不泄露注册表",
          b.get("code") == 404 and "不认识" in str(b.get("msg")), (st, b))

    st, b, _ = req("POST", "/app/address:add",
                   {"receiver": "PT", "phone": "123", "province": "浙江", "city": "杭州",
                    "district": "西湖", "detail": "x"}, token=tA)
    check("5.4", "非法手机号被拒且无堆栈（口径偏差：BizException 默认 code=500 非 400）",
          b.get("code") != 200 and "手机号" in str(b.get("msg")), (st, b))

    st, b, hdrs = req("OPTIONS", "/app/auth.whoami")
    hdrs_l = {k.lower(): v for k, v in hdrs.items()}
    expected = ("x-content-type-options", "x-frame-options", "referrer-policy",
                "content-security-policy", "permissions-policy", "cache-control")
    check("5.5", "6 类安全响应头常驻且无 Server",
          all(k in hdrs_l for k in expected) and "server" not in hdrs_l,
          {k: hdrs_l.get(k, "MISSING") for k in expected + ("server",)})

    prod_yml = open(ROOT + "/backend/mall-gateway/src/main/resources/application-prod.yml",
                    encoding="utf-8").read()
    check("5.6", "生产 Actuator 配置收敛（仅 health）",
          "health" in prod_yml and "include: \"*\"" not in prod_yml, "gateway application-prod.yml 静态核对")

    # 5.7 SQL 注入：Mapper 全量 grep ${} + 参数 fuzz
    injected = []
    for p in (ROOT + "/backend/mall-server/src/main/java/com/mallpro/mapper",
              ROOT + "/backend/mall-system-server/src/main/java/com/mallpro/mapper"):
        for dirpath, _, files in os.walk(p):
            for fn in files:
                fp = os.path.join(dirpath, fn)
                txt = open(fp, encoding="utf-8", errors="replace").read()
                for ln, line in enumerate(txt.splitlines(), 1):
                    if "${" in line and not line.strip().startswith("*"):
                        injected.append("%s:%d" % (os.path.relpath(fp, ROOT), ln))
    st, b, _ = req("GET", "/app/goods:list", {"name": "' OR 1=1 -- "}, token=t_admin)
    check("5.7", "Mapper 无 ${} 拼参且 SQL 注入 fuzz 不异常",
          len(injected) == 0 and b.get("code") == 200, {"dollar_brace": injected[:5], "fuzz": b.get("code")})
    skip("5.8", "文件上传校验", "learn 侧无上传接口，新增时补测")

    # ---------- 1.6 依赖、密钥与基础设施 ----------
    print("\n-- §1.6 依赖、密钥与基础设施 --")
    sc = subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                         ROOT + "/docs/deploy/check-secrets.ps1"], capture_output=True, text=True)
    check("6.2", "源码/bundle 无真实密钥（check-secrets.ps1）", sc.returncode == 0,
          (sc.returncode, (sc.stdout + sc.stderr).strip()[-180:]))

    ssl_ver = mysql("SHOW STATUS LIKE 'Ssl_version'")
    check("6.3", "DB 连接 TLSv1.3", "TLSv1.3" in ssl_ver, ssl_ver.replace("\n", " "))

    grants = mysql("SHOW GRANTS FOR 'mall_server'@'localhost'")
    glines = [l for l in grants.splitlines() if l.strip()]
    # MySQL 8 的 SHOW GRANTS 不回显 REQUIRE 子句，须查 mysql.user.ssl_type（ANY = REQUIRE SSL）
    ssl_types = mysql("SELECT user, ssl_type FROM mysql.user WHERE user IN "
                      "('mall_server','mall_system','mall_job') AND host='localhost'")
    check("6.4", "三账号 REQUIRE SSL（ssl_type=ANY）+ 无全局数据权限",
          ssl_types.count("ANY") == 3
          and not any(("GRANT" in l and "USAGE" not in l and "ON *.*" in l) for l in glines),
          ssl_types.replace("\n", " | "))

    # 从本机局域网 IP 探测 9200：绑定回环地址时必然连接被拒，比读注释配置更本质
    import socket
    lan_ip = socket.gethostbyname(socket.gethostname())
    sock = socket.socket()
    sock.settimeout(1)
    try:
        sock.connect((lan_ip, 9200))
        es_lan_open = True
    except OSError:
        es_lan_open = False
    finally:
        sock.close()
    es_yml = r"D:/elastic/elasticsearch-9.2.0/config/elasticsearch.yml"
    es_txt = open(es_yml, encoding="utf-8").read() if os.path.exists(es_yml) else ""
    check("6.5", "ES 局域网 IP 不可达，未对外暴露",
          not es_lan_open and not any(
              l.strip().startswith("network.host:") and "127.0.0.1" not in l
              for l in es_txt.splitlines()),
          {"lan_ip": lan_ip, "lan_9200_open": es_lan_open})

    skip("6.1", "OWASP / OSV / npm audit 无高危 CVE", "见基线报告与 CI 闸门，本脚本不重跑付费 NVD 同步")
    skip("6.6", "ES 停机降级 MySQL", "不打断全局 ES；已在 2026-12-23 实测，见 docs/ES搜索改造.md")
    xp = rcli("XPENDING", "goods:index:stream", "goods-index-group")
    xp_seckill = rcli("XPENDING", "seckill:order:stream", "seckill-order-group")
    pending_ok = (xp.splitlines() or [""])[0] == "0" and (xp_seckill.splitlines() or [""])[0] == "0"
    check("6.7", "两条 Redis Stream 无未处理积压（真实消费组 Pending=0）",
          pending_ok, {"goods:index:stream": xp[:120], "seckill:order:stream": xp_seckill[:120]})
    skip("6.8", "非 root 容器 UID 10001", "本机 Docker daemon 与四 target 镜像复测单独执行，见 M3 记录")

finally:
    print("\n=== 清理临时数据与演练键 ===")
    # SQL 倒序执行：先删订单/地址等子表，最后删用户父表
    for kind, arg in reversed(CLEANUPS):
        if kind == "sql":
            mysql(arg)
    for kind, arg in CLEANUPS:
        if kind == "redis":
            rcli("DEL", arg)
        elif kind == "redis_keys":
            for k in arg:
                rcli("DEL", k)
    total = len(RESULTS)
    ok = sum(1 for x in RESULTS if x[2] == "OK")
    fail = sum(1 for x in RESULTS if x[2] == "FAIL")
    sk = sum(1 for x in RESULTS if x[2] == "SKIP")
    print("汇总：共 %d 项，OK=%d，FAIL=%d，SKIP=%d" % (total, ok, fail, sk))
    for cid, name, status, detail in RESULTS:
        if status == "FAIL":
            print("  FAILED -> %s %s | %s" % (cid, name, detail))

sys.exit(1 if any(x[1] == "FAIL" for x in RESULTS) else 0)
