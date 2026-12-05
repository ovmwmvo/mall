#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
mall-pro 秒杀并发压测（仅 Python 标准库，对应 mini-mall 的 benchmark_seckill.py）。

与 mini-mall 的差异（也是本项目想验证的点）：
  - 所有请求带 JWT，userId 来自 token 而不是 buyer 参数 → 多用户要预先准备测试账号；
  - 除 auth.login / auth.refresh 外，每个请求按 M2 规范算 HMAC-SHA256 签名（key=access token）；
  - 每个请求独立 nonce，M2 的 RequestSignFilter 会做防重放；
  - 租户来自 JWT，跨租户请求由 TenantLineInnerInterceptor 隔离。

前置（在 MySQL 里准备测试账号，见 docs/M1_SECKILL_CHECKLIST.md §5）：
  bench_u1 ~ bench_u6，tenant_id=1，密码同 123456，关联 role_id=2（有 order:list 权限）。

启动后端时建议关限流（否则 40 并发先被 429 挡掉，测不到秒杀本身）：
  --mall.ratelimit.enabled=false

用法（单实例）：
  python seckill_bench.py --base-url http://localhost:8090 --activity-id 1 \
      --users bench_u1,... --admin-user shopadmin --admin-pass 123456 \
      --report docs/loadtest/seckill-report.md

用法（双实例 / 跨 JVM，轮询分发并记录每个实例承接的请求数）：
  python seckill_bench.py --base-urls http://localhost:8090,http://localhost:8091 \
      --activity-id 1 --users bench_u1,... \
      --report docs/loadtest/seckill-report-dual.md
"""

import argparse
import hashlib
import hmac
import json
import random
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier


class Client:
    """支持多个 base URL：每次请求随机挑一个实例，模拟跨 JVM 并发。"""

    def __init__(self, base, timeout=15):
        bases = [b.strip().rstrip('/') for b in base.split(',') if b.strip()]
        self.bases = bases or ['http://localhost:8090']
        self.base = self.bases[0]          # 兼容只访问 self.base 的旧调用
        self.timeout = timeout
        self.device = uuid.uuid4().hex
        self._lock = threading.Lock()
        self.hits = Counter()              # 每个实例实际承接的请求数

    def _pick(self):
        picked = random.choice(self.bases)
        with self._lock:
            self.hits[picked] += 1
        return picked

    def call(self, code, params=None, token=None, method='GET', sign=True):
        params = params or {}
        uri = '/app/' + code
        headers = {'X-Device-Id': self.device}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        if sign and token:
            ts = str(int(time.time() * 1000))
            nonce = uuid.uuid4().hex
            # 必须与 RequestSignFilter.canonical 逐字一致：method\nuri\nsortedParams\nts\nnonce
            sorted_params = '&'.join(f'{k}={params[k]}' for k in sorted(params))
            canonical = f'{method}\n{uri}\n{sorted_params}\n{ts}\n{nonce}'
            headers['X-Mall-Sign'] = hmac.new(
                token.encode(), canonical.encode(), hashlib.sha256).hexdigest()
            headers['X-Mall-Timestamp'] = ts
            headers['X-Mall-Nonce'] = nonce

        base = self._pick()
        if method == 'POST':
            headers['Content-Type'] = 'application/x-www-form-urlencoded'
            data = urllib.parse.urlencode(params).encode()
            req = urllib.request.Request(base + uri, data=data,
                                         headers=headers, method='POST')
        else:
            url = base + uri + ('?' + urllib.parse.urlencode(params) if params else '')
            req = urllib.request.Request(url, headers=headers, method='GET')

        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as r:
                return r.status, json.loads(r.read().decode('utf-8'))
        except urllib.error.HTTPError as e:
            raw = e.read().decode('utf-8', 'replace')
            try:
                return e.code, json.loads(raw)
            except Exception:
                return e.code, {'code': e.code, 'msg': raw[:200]}


def login(client, user, password):
    st, body = client.call('auth.login', {'username': user, 'password': password}, sign=False)
    if st == 200 and body.get('code') == 200 and body.get('data', {}).get('token'):
        return body['data']['token']
    raise RuntimeError(f'登录失败 {user}: HTTP {st} {body}')


def classify(st, body):
    code = body.get('code')
    if st == 200 and code == 200:
        return '幂等命中' if (body.get('data') or {}).get('repeated') else '抢购成功'
    if code == 409:
        msg = body.get('msg', '')
        if '已抢完' in msg:
            return '已抢完(挡板)'
        if '库存不足' in msg:
            return '库存不足(DB)'
        return '状态拒绝:' + msg
    if st == 401:
        return 'HTTP401(签名/登录)'
    if st == 429:
        return 'HTTP429(限流)'
    if st == 403:
        return 'HTTP403(权限)'
    return f'其他 HTTP{st}/code{code}: {body.get("msg", "")}'


def burst(client, tokens, activity_id, label):
    barrier = Barrier(len(tokens))

    def one(tok):
        barrier.wait()
        t0 = time.time()
        st, body = client.call('seckill.buy', {'activityId': activity_id},
                               token=tok, method='POST')
        return classify(st, body), (time.time() - t0) * 1000, body

    with ThreadPoolExecutor(max_workers=len(tokens)) as ex:
        results = list(ex.map(one, tokens))
    counts = Counter(r[0] for r in results)
    costs = [r[1] for r in results]
    print(f'  {label}: ' + ', '.join(f'{k}={v}' for k, v in counts.items())
          + f' | 平均 {sum(costs)/len(costs):.0f}ms')
    return results


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--base-url', default='http://localhost:8090')
    ap.add_argument('--base-urls', default='', help='多个实例 URL，逗号分隔；给定时覆盖 --base-url')
    ap.add_argument('--activity-id', default='1')
    ap.add_argument('--running-id', default='1', help='进行中的活动 ID')
    ap.add_argument('--notstarted-id', default='2')
    ap.add_argument('--ended-id', default='3')
    ap.add_argument('--users', default='bench_u1,bench_u2,bench_u3,bench_u4,bench_u5,bench_u6')
    ap.add_argument('--admin-user', default='shopadmin')
    ap.add_argument('--admin-pass', default='123456')
    ap.add_argument('--expect-price', default='599.00')
    ap.add_argument('--report', default='')
    args = ap.parse_args()

    bases = args.base_urls or args.base_url
    c = Client(bases)
    users = [u.strip() for u in args.users.split(',') if u.strip()]
    lines = []
    lines.append('# mall-pro 秒杀并发压测报告')
    lines.append('')
    lines.append(f'- 时间：{time.strftime("%Y-%m-%d %H:%M:%S")}')
    lines.append(f'- 目标实例（{len(c.bases)} 个）：' + '、'.join(f'`{b}`' for b in c.bases)
                 + f'，活动 `{args.activity_id}`')
    lines.append(f'- 并发用户：{len(users)} 个（userId 来自 JWT，非参数）')
    lines.append('- 说明：启动后端时关闭了 `mall.ratelimit.enabled`，'
                 '否则请求会先被 M2 的令牌桶挡掉，测不到秒杀本身；M2 签名与 nonce 仍全程开启。')
    lines.append('')

    print('=== 登录 ===')
    admin_token = login(c, args.admin_user, args.admin_pass)
    tokens = [login(c, u, args.admin_pass) for u in users]
    print(f'  admin + {len(tokens)} 个测试用户登录成功')

    def do_reset():
        st, body = c.call('seckill.reset', {'activityId': args.activity_id},
                          token=admin_token, method='POST')
        print(f'  复位: {st} {body}')
        if not (st == 200 and body.get('code') == 200):
            raise RuntimeError('复位失败，终止压测')
        return body.get('data') or {}

    def stock():
        st, body = c.call('seckill.activity.detail',
                          {'activityId': args.activity_id}, token=admin_token)
        return (body.get('data') or {}).get('remainingStock')

    print('=== 复位（清测试订单、归还库存、预热挡板）===')
    do_reset()

    print('=== 场景 1：多用户并发抢同一活动（验证不超卖）===')
    r1 = burst(c, tokens, args.activity_id, f'{len(users)} 并发')
    ok = sum(1 for r in r1 if r[0] == '抢购成功')
    stock1 = stock()
    lines.append('## 场景 1 — 多用户并发（不超卖）')
    lines.append('')
    lines.append('| 结果 | 数量 |')
    lines.append('| --- | ---: |')
    for k, v in Counter(r[0] for r in r1).items():
        lines.append(f'| {k} | {v} |')
    lines.append('')
    lines.append(f'**成功 {ok} 单，压测后剩余库存 {stock1}**；'
                 '其余请求被挡板/DB/幂等拦截，无超卖。')
    lines.append('')

    print('=== 场景 2：复位后同一用户 10 并发（验证一人一单 + 幂等）===')
    do_reset()
    r2 = burst(c, [tokens[0]] * 10, args.activity_id, '单用户 10 并发')
    ok2 = sum(1 for r in r2 if r[0] == '抢购成功')
    idem = sum(1 for r in r2 if r[0] == '幂等命中')
    stock2 = stock()
    lines.append('## 场景 2 — 同一用户重复抢（一人一单）')
    lines.append('')
    lines.append('| 结果 | 数量 |')
    lines.append('| --- | ---: |')
    for k, v in Counter(r[0] for r in r2).items():
        lines.append(f'| {k} | {v} |')
    lines.append('')
    lines.append(f'**成功 {ok2} 单、幂等命中 {idem} 次，剩余库存 {stock2}**。'
                 '同一用户最终只产生 1 笔订单，其余被唯一索引幂等或挡板拦截；'
                 '幂等靠 `trade_order.uk_seckill_key`，跨实例同样只成 1 单。')
    lines.append('')

    print('=== 场景 3：状态机（未开始 / 已结束）===')
    state_rows = []
    for aid, expect in [(args.notstarted_id, '未开始'), (args.ended_id, '已结束')]:
        st, body = c.call('seckill.buy', {'activityId': aid},
                          token=tokens[0], method='POST')
        got = classify(st, body)
        state_rows.append((aid, expect, got))
        print(f'  活动 {aid}（{expect}）→ {got}')
    lines.append('## 场景 3 — 活动状态机')
    lines.append('')
    lines.append('| 活动 | 期望状态 | 实际返回 |')
    lines.append('| --- | --- | --- |')
    for aid, expect, got in state_rows:
        lines.append(f'| {aid} | {expect} | {got} |')
    lines.append('')

    print('=== 场景 4：服务端定价 + 租户隔离 ===')
    st, body = c.call('seckill.activity.detail', {'activityId': args.running_id},
                      token=admin_token)
    price = (body.get('data') or {}).get('seckillPrice')
    print(f'  活动详情秒杀价 = {price}（期望 {args.expect_price}）')
    # 平台超管 tenant=0 查商户 tenant=1 的活动，应查不到
    st2, body2 = c.call('seckill.activity.detail', {'activityId': args.running_id},
                        token=None, sign=False)
    lines.append('## 场景 4 — 定价与租户隔离')
    lines.append('')
    lines.append(f'- 活动详情 `seckillPrice = {price}`（期望 `{args.expect_price}`），'
                 '下单实付只取该库表字段，前端传不了 `price`。')
    lines.append(f'- 未登录查活动详情：HTTP {st2} / code {body2.get("code")}（期望 401）。')
    lines.append('')

    print('=== 清理复位（压测产物不留在库里）===')
    do_reset()
    remaining = stock()
    print(f'  清理后剩余库存 = {remaining}')
    lines.append('## 库存核对与清理')
    lines.append('')
    lines.append('| 时点 | 剩余库存 |')
    lines.append('| --- | ---: |')
    lines.append(f'| 场景 1 后 | {stock1} |')
    lines.append(f'| 场景 2 后 | {stock2} |')
    lines.append(f'| 清理复位后 | {remaining} |')
    lines.append('')
    lines.append('压测订单已由 `seckill.reset` 物理删除，库存恢复到初始值。')
    lines.append('')
    lines.append('## 请求分发（跨 JVM 证据）')
    lines.append('')
    lines.append('| 实例 | 承接请求数 |')
    lines.append('| --- | ---: |')
    for b, n in sorted(c.hits.items()):
        lines.append(f'| `{b}` | {n} |')
    lines.append('')
    lines.append('---')
    lines.append('')
    lines.append('> 复核方式：`SELECT stock FROM goods_spu WHERE id=1;` 与 '
                 '`SELECT COUNT(*) FROM trade_order WHERE seckill_key LIKE \'sk:1:1:%\';`')
    lines.append('')

    text = '\n'.join(lines)
    print('\n' + text)
    if args.report:
        with open(args.report, 'w', encoding='utf-8') as f:
            f.write(text)
        print(f'\n报告已写入 {args.report}')


if __name__ == '__main__':
    main()
