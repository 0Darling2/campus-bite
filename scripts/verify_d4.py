#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Phase D4 验收脚本：seckill-service + 秒杀三服务链路（Lua → MQ → order 落单 → catalog DB 扣库存）。

覆盖内容（§10.3 S1–S6 + §10.6 G10/G11）：
  S1  正常秒杀：网关 POST /voucher-order/seckill/{id} → 返回 orderId；短暂等待后
      tb_order(channel=2) + tb_order_item(voucher_id) + tb_seckill_deduction 各 1 条，
      tb_seckill_voucher.stock-1，Redis stock-1 且 seckill:order:{id} 记录用户；重复下单返回 2；
      券不存在/已结束/未开始分别返回对应中文提示；
  S2  Lua 并发抢：8 个不同用户并发抢 stock=5 → 恰好 5 成功 3 库存不足，不超卖；一人一单重复返回 2；
  S3  模拟 MQ 发送失败（内部故障注入开关 + X-Internal-Token）：返回“系统繁忙，请稍后重试”，
      Redis 库存与 seckill:order 回滚、无“已扣无单”；关闭故障注入后同一用户可重试成功；
  S4  重复消费同一消息（G11）：直接向 RabbitMQ 投递同一 orderId 的 3 份 order.seckill.create 消息，
      及重复的 catalog.seckill.deduct 事件 + 内部 HTTP 幂等调用 → 订单仅 1 行、扣减仅 1 条、DB 库存只减 1；
  S5  Lua 脚本审查：seckill.lua / seckill_compensate.lua / legacy seckill.lua 均不含 xadd / stream.orders；
      旧单体 VoucherOrderController、SeckillVoucherListener 已删除且 legacy 8090 秒杀入口返回 404；
  S6  死信队列重试：向 seckill.dlx.exchange → order.seckill.create.dlq 投递合法消息 → 可落单并扣 DB 库存；
      重复投递同一 DLQ 消息幂等跳过、不重复扣库存；
  G10 秒杀三服务链路（仅一条 tb_order(channel=2)、tb_seckill_deduction 一条、DB 库存减 1、tb_voucher_order 无新增）；
  G11 秒杀消息重复/并发（order 与 catalog 消费者并发重复消费均幂等）；
  安全：未登录 401 / 商家 403 / 直连 8084 伪造 X-User-* 401 / 内部测试端点无 token 401 /
      经网关访问 /internal/** 404 / catalog 内部接口无 token 401；
  额外：catalog DB 库存为 0 时内部扣减返回 fail 且不写扣减记录（漂移保护）。

运行前提：
  - campus-catalog-service :8082（CAMPUS_MQ_ENABLED=true）
  - campus-order-service   :8083（CAMPUS_MQ_ENABLED=true，D3 的 8s 超时等短配置可保留）
  - campus-seckill-service :8084（必须带内部测试端点开关：CAMPUS_SECKILL_TEST_ENDPOINT_ENABLED=true）
  - campus-gateway         :18080（或 --gateway 指定）
  - campus-legacy          :8090（D4 版本，已移除旧秒杀入口/监听器）
  - 本机 RabbitMQ 5672 与 management 15672（guest/guest，可用 env 覆盖）
  - 环境变量 DB_PASSWORD 可用于 mysql CLI（脚本不打印密码）

脚本只使用 Python 标准库 + 系统 mysql CLI 管理 D4 临时 fixture：
  - 在 campus_catalog 创建临时秒杀券 9001(库存10)/9002(库存5)/9003(已结束)/9004(未开始)/
    9006(DLQ 用,库存5)/9008(DB 库存0漂移测试)，finally 中全部清理；
  - 清理本次产生的秒杀订单、订单明细、tb_seckill_deduction、Redis seckill:stock/order/meta:900*、
    本次新建的 seckill:compensated:*、脚本自建 login:token:*、rate:gw:* 限流键；
  - 绝不 FLUSH Redis，不触碰种子券 1/3/11 和遗留 stream.orders。

用法：
  python scripts/verify_d4.py --gateway http://127.0.0.1:18080 \
      --report docs/evidence/d4_verify_report.txt
"""
import argparse
import base64
import http.client
import json
import os
import random
import subprocess
import sys
import threading
import time
import urllib.parse
import uuid

GATEWAY_BASE = os.environ.get("GATEWAY_BASE", "http://127.0.0.1:18080").rstrip("/")
SECKILL_BASE = os.environ.get("SECKILL_BASE", "http://127.0.0.1:8084").rstrip("/")
ORDER_BASE = os.environ.get("ORDER_BASE", "http://127.0.0.1:8083").rstrip("/")
CATALOG_BASE = os.environ.get("CATALOG_BASE", "http://127.0.0.1:8082").rstrip("/")
LEGACY_BASE = os.environ.get("LEGACY_BASE", "http://127.0.0.1:8090").rstrip("/")
RABBIT_MGMT = os.environ.get("RABBITMQ_MGMT", "http://127.0.0.1:15672").rstrip("/")
RABBIT_USER = os.environ.get("RABBITMQ_USER", "guest")
RABBIT_PASS = os.environ.get("RABBITMQ_PASSWORD", "guest")

REDIS_HOST = os.environ.get("REDIS_HOST", "127.0.0.1")
REDIS_PORT = int(os.environ.get("REDIS_PORT", "6379"))
GATEWAY_TOKEN = os.environ.get("CAMPUS_GATEWAY_TOKEN", "campus-dev-gateway-token-change-me")
INTERNAL_TOKEN = os.environ.get("CAMPUS_INTERNAL_TOKEN", "campus-dev-internal-token-change-me")

PHONES = {
    "student": os.environ.get("VERIFY_PHONE_STUDENT", "13800138002"),
    "admin": os.environ.get("VERIFY_PHONE_ADMIN", "13900000000"),
    "merchant_a": os.environ.get("VERIFY_PHONE_MERCHANT_A", "13900000001"),
}

TEMP_VOUCHER_IDS = [9001, 9002, 9003, 9004, 9006, 9008]
TITLE_MAIN = "D4-秒杀测试单人餐"
PRICE_MAIN = 999

results = []
created_tokens = []
tracked_order_ids = []


def record(case_id, name, ok, detail=""):
    status = "PASS" if ok else "FAIL"
    results.append((case_id, name, status, detail))
    line = f"[{status}] {case_id} {name}"
    if detail:
        line += f" :: {detail}"
    print(line, flush=True)


# ----------------------------------------------------------------------------
# HTTP / Redis / MySQL / RabbitMQ 基础工具
# ----------------------------------------------------------------------------
def http_request(base, method, path, headers=None, body=None, timeout=20):
    parsed = urllib.parse.urlparse(base)
    conn = http.client.HTTPConnection(parsed.hostname, parsed.port or 80, timeout=timeout)
    hdrs = dict(headers or {})
    payload = None
    if body is not None:
        if isinstance(body, (dict, list)):
            payload = json.dumps(body, ensure_ascii=False).encode("utf-8")
            hdrs.setdefault("Content-Type", "application/json;charset=UTF-8")
        elif isinstance(body, str):
            payload = body.encode("utf-8")
        else:
            payload = body
    try:
        conn.request(method, path, body=payload, headers=hdrs)
        resp = conn.getresponse()
        raw = resp.read()
        text = raw.decode("utf-8", errors="replace")
        resp_headers = {k.lower(): v for k, v in resp.getheaders()}
        try:
            data = json.loads(text) if text else None
        except ValueError:
            data = None
        return resp.status, resp_headers, text, data
    finally:
        conn.close()


def gw(method, path, token=None, headers=None, body=None, timeout=20):
    h = dict(headers or {})
    if token:
        h["authorization"] = token
    return http_request(GATEWAY_BASE, method, path, h, body, timeout)


def is_result_envelope(data):
    return isinstance(data, dict) and "success" in data and "errorMsg" in data and "data" in data


class RedisClient:
    """极简 RESP 客户端（标准库 socket），只用于读取/清理本次验收相关的 Redis 键。"""

    def __init__(self, host, port, timeout=5):
        self.sock = socket_create_connection((host, port), timeout=timeout)
        self.fp = self.sock.makefile("rb")

    def close(self):
        try:
            self.fp.close()
        finally:
            self.sock.close()

    def cmd(self, *args):
        out = [f"*{len(args)}\r\n".encode()]
        for a in args:
            b = str(a).encode("utf-8")
            out.append(f"${len(b)}\r\n".encode() + b + b"\r\n")
        self.sock.sendall(b"".join(out))
        return self._read()

    def _read(self):
        line = self.fp.readline()
        if not line:
            raise ConnectionError("redis connection closed")
        prefix, rest = line[:1], line[1:-2]
        if prefix == b"+":
            return rest.decode("utf-8", "replace")
        if prefix == b"-":
            raise RuntimeError("redis error: " + rest.decode("utf-8", "replace"))
        if prefix == b":":
            return int(rest)
        if prefix == b"$":
            n = int(rest)
            if n < 0:
                return None
            return self.fp.read(n + 2)[:-2].decode("utf-8", "replace")
        if prefix == b"*":
            n = int(rest)
            if n < 0:
                return None
            return [self._read() for _ in range(n)]
        raise RuntimeError("unexpected RESP response: " + repr(line))


def socket_create_connection(addr, timeout=5):
    # 延迟 import，避免顶部与标准库命名冲突
    import socket as _socket
    return _socket.create_connection(addr, timeout=timeout)


def scan_keys(redis, pattern, count=200):
    keys = []
    cursor = "0"
    while True:
        cursor, batch = redis.cmd("SCAN", cursor, "MATCH", pattern, "COUNT", str(count))
        if batch:
            keys.extend(batch)
        if cursor == "0":
            return keys


def clear_rate_limit_keys(redis):
    """只清理网关限流键 rate:gw:*（SCAN 遍历后精确 DEL，不做 FLUSH）。"""
    keys = scan_keys(redis, "rate:gw:*")
    if keys:
        redis.cmd("DEL", *keys)
    return len(keys)


def mysql_query(sql):
    env = dict(os.environ)
    env["MYSQL_PWD"] = os.environ.get("DB_PASSWORD", "")
    cmd = ["mysql", "-uroot", "--default-character-set=utf8mb4", "-N", "-B", "-e", sql]
    p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env)
    if p.returncode != 0:
        raise RuntimeError("mysql failed: " + (p.stderr or "").strip()[:300])
    rows = []
    for line in p.stdout.splitlines():
        if line != "":
            rows.append(line.split("\t"))
    return rows


def mysql_exec(sql):
    mysql_query(sql)


def scalar(sql, default=None):
    rows = mysql_query(sql)
    if not rows or not rows[0]:
        return default
    v = rows[0][0]
    return default if v == "NULL" else v


def db_stock(voucher_id):
    return int(scalar(f"SELECT stock FROM campus_catalog.tb_seckill_voucher WHERE voucher_id={int(voucher_id)}", "-1"))


def db_order_count(order_id):
    return int(scalar(f"SELECT COUNT(*) FROM campus_order.tb_order WHERE id={int(order_id)}", "0"))


def db_item_count(order_id):
    return int(scalar(f"SELECT COUNT(*) FROM campus_order.tb_order_item WHERE order_id={int(order_id)}", "0"))


def db_deduction_count(order_id):
    return int(scalar(f"SELECT COUNT(*) FROM campus_catalog.tb_seckill_deduction WHERE order_id={int(order_id)}", "0"))


def db_deduction_voucher_count(voucher_id):
    return int(scalar(f"SELECT COUNT(*) FROM campus_catalog.tb_seckill_deduction WHERE voucher_id={int(voucher_id)}", "0"))


def db_orders_by_voucher_count(voucher_id):
    return int(scalar("SELECT COUNT(*) FROM campus_order.tb_order o "
                      "JOIN campus_catalog.tb_seckill_deduction d ON d.order_id=o.id "
                      f"WHERE d.voucher_id={int(voucher_id)}", "0"))


def db_voucher_order_total():
    try:
        return int(scalar("SELECT COUNT(*) FROM campus_db.tb_voucher_order", "0"))
    except Exception:
        return -1


def redis_stock(redis, voucher_id):
    v = redis.cmd("GET", f"seckill:stock:{voucher_id}")
    return None if v is None else int(v)


def rabbit_mgmt_request(method, path, body=None):
    parsed = urllib.parse.urlparse(RABBIT_MGMT)
    conn = http.client.HTTPConnection(parsed.hostname, parsed.port or 15672, timeout=10)
    auth = base64.b64encode(f"{RABBIT_USER}:{RABBIT_PASS}".encode()).decode()
    headers = {"Authorization": "Basic " + auth, "Content-Type": "application/json"}
    payload = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    try:
        conn.request(method, path, body=payload, headers=headers)
        resp = conn.getresponse()
        raw = resp.read().decode("utf-8", errors="replace")
        try:
            data = json.loads(raw) if raw else None
        except ValueError:
            data = None
        return resp.status, data, raw
    finally:
        conn.close()


def rabbit_publish(exchange, routing_key, payload_obj):
    """通过 RabbitMQ management HTTP API 发布一条 JSON 消息（验收脚本模拟重复/死信投递）。"""
    body = {
        "properties": {"content_type": "application/json", "delivery_mode": 2},
        "routing_key": routing_key,
        "payload": json.dumps(payload_obj, ensure_ascii=False),
        "payload_encoding": "string",
    }
    st, data, raw = rabbit_mgmt_request("POST", f"/api/exchanges/%2F/{exchange}/publish", body)
    return st == 200 and isinstance(data, dict) and data.get("routed") is True, f"status={st} {raw[:120]}"


def rabbit_queue_messages(name):
    st, data, _ = rabbit_mgmt_request("GET", f"/api/queues/%2F/{urllib.parse.quote(name, safe='')}")
    if st == 200 and isinstance(data, dict):
        return int(data.get("messages", 0))
    return None


def login(redis, phone):
    status, _, text, data = gw("POST", "/user/code?phone=" + phone)
    if status != 200 or not data or not data.get("success"):
        raise RuntimeError(f"send code failed phone={phone} status={status} body={text[:200]}")
    code = data.get("data")
    if not code or len(str(code)) != 6:
        raise RuntimeError(f"dev verification code not returned: {text[:200]}")
    status, _, text, data = gw("POST", "/user/login", body={"phone": phone, "code": str(code)})
    if status != 200 or not data or not data.get("success") or not data.get("data"):
        raise RuntimeError(f"login failed phone={phone} status={status} body={text[:200]}")
    token = data["data"]
    created_tokens.append(token)
    return token


def make_student_token(redis, user_id, nick):
    """直接写 Redis 登录态模拟另一名学生（不新增永久测试账号，finally 删除该 key）。"""
    tok = "d4s-" + uuid.uuid4().hex
    redis.cmd("HSET", "login:token:" + tok, "id", str(user_id), "nickName", nick, "icon", "", "role", "0")
    redis.cmd("EXPIRE", "login:token:" + tok, 1800)
    created_tokens.append(tok)
    return tok


def seckill(token, voucher_id):
    return gw("POST", f"/voucher-order/seckill/{int(voucher_id)}", token=token)


def wait_until(fn, timeout=8.0, interval=0.2):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        try:
            last = fn()
            if last:
                return last
        except Exception:
            last = None
        time.sleep(interval)
    return last


_order_seq = random.randint(0, 900)
_seq_lock = threading.Lock()


def gen_order_id():
    """生成不与正式订单冲突的测试 orderId（毫秒时间戳 * 1000 + 实测序号，落在 bigint 范围内）。"""
    global _order_seq
    with _seq_lock:
        _order_seq += 1
        return int(time.time() * 1000) * 1000 + (_order_seq % 1000)


# ----------------------------------------------------------------------------
# 临时 fixture 创建 / 清理
# ----------------------------------------------------------------------------
def cleanup_fixture(redis, marker_keys_before=None):
    ids = ",".join(str(x) for x in TEMP_VOUCHER_IDS)
    order_ids = ",".join(str(int(x)) for x in tracked_order_ids) if tracked_order_ids else "-1"
    ids_in = ",".join(str(int(x)) for x in tracked_order_ids) if tracked_order_ids else "-1"
    # 只清理临时券 9001..9008 关联的订单/明细/扣减记录，以及脚本按 orderId 跟踪的测试订单
    sql = f"""
    DELETE FROM campus_order.tb_order_item
      WHERE voucher_id BETWEEN 9001 AND 9008
         OR order_id IN (SELECT order_id FROM campus_catalog.tb_seckill_deduction WHERE voucher_id BETWEEN 9001 AND 9008)
         OR order_id IN ({ids_in});
    DELETE FROM campus_order.tb_order
      WHERE id IN (SELECT order_id FROM campus_catalog.tb_seckill_deduction WHERE voucher_id BETWEEN 9001 AND 9008)
         OR id IN ({ids_in});
    DELETE FROM campus_catalog.tb_seckill_deduction
      WHERE voucher_id BETWEEN 9001 AND 9008 OR order_id IN ({ids_in});
    DELETE FROM campus_catalog.tb_seckill_voucher WHERE voucher_id BETWEEN 9001 AND 9008;
    DELETE FROM campus_catalog.tb_voucher WHERE id BETWEEN 9001 AND 9008;
    """
    try:
        mysql_exec(sql)
    except Exception as e:
        print(f"[WARN] cleanup mysql error: {e}", flush=True)
    if redis is not None:
        keys = []
        for vid in range(9001, 9009):
            keys.extend([f"seckill:stock:{vid}", f"seckill:order:{vid}", f"seckill:meta:{vid}"])
        try:
            redis.cmd("DEL", *keys)
        except Exception as e:
            print(f"[WARN] cleanup redis keys error: {e}", flush=True)
        if marker_keys_before is not None:
            try:
                now_keys = set(scan_keys(redis, "seckill:compensated:*"))
                new_keys = [k for k in now_keys if k not in marker_keys_before]
                if new_keys:
                    redis.cmd("DEL", *new_keys)
            except Exception as e:
                print(f"[WARN] cleanup compensated markers error: {e}", flush=True)


def create_fixture():
    # 先清理上次异常中断可能残留的同范围临时数据
    cleanup_fixture(None)
    sql = """
    INSERT INTO campus_catalog.tb_voucher(id,shop_id,title,sub_title,rules,pay_value,actual_value,type,status) VALUES
      (9001,1,'D4-秒杀测试单人餐','','',999,2000,1,1),
      (9002,1,'D4-秒杀并发测试餐','','',500,1000,1,1),
      (9003,1,'D4-秒杀已结束餐','','',500,1000,1,1),
      (9004,1,'D4-秒杀未开始餐','','',500,1000,1,1),
      (9006,1,'D4-秒杀DLQ测试餐','','',888,1600,1,1),
      (9008,1,'D4-秒杀DB零库存餐','','',600,1200,1,1);
    INSERT INTO campus_catalog.tb_seckill_voucher(voucher_id,stock,begin_time,end_time) VALUES
      (9001,10,'2020-01-01 00:00:00','2035-01-01 00:00:00'),
      (9002,5,'2020-01-01 00:00:00','2035-01-01 00:00:00'),
      (9003,10,'2020-01-01 00:00:00','2021-01-01 00:00:00'),
      (9004,10,'2035-01-01 00:00:00','2036-01-01 00:00:00'),
      (9006,5,'2020-01-01 00:00:00','2035-01-01 00:00:00'),
      (9008,0,'2020-01-01 00:00:00','2035-01-01 00:00:00');
    """
    mysql_exec(sql)


def main():
    global GATEWAY_BASE, SECKILL_BASE, ORDER_BASE, CATALOG_BASE, LEGACY_BASE, RABBIT_MGMT
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", default="")
    parser.add_argument("--gateway", default=GATEWAY_BASE)
    parser.add_argument("--seckill", default=SECKILL_BASE)
    parser.add_argument("--order", default=ORDER_BASE)
    parser.add_argument("--catalog", default=CATALOG_BASE)
    parser.add_argument("--legacy", default=LEGACY_BASE)
    parser.add_argument("--rabbit-mgmt", default=RABBIT_MGMT)
    args = parser.parse_args()
    GATEWAY_BASE = args.gateway.rstrip("/")
    SECKILL_BASE = args.seckill.rstrip("/")
    ORDER_BASE = args.order.rstrip("/")
    CATALOG_BASE = args.catalog.rstrip("/")
    LEGACY_BASE = args.legacy.rstrip("/")
    RABBIT_MGMT = args.rabbit_mgmt.rstrip("/")

    lines = [
        "Phase D4 verification report",
        "time: " + time.strftime("%Y-%m-%d %H:%M:%S"),
        f"gateway: {GATEWAY_BASE}",
        f"seckill: {SECKILL_BASE}",
        f"order:   {ORDER_BASE}",
        f"catalog: {CATALOG_BASE}",
        f"legacy:  {LEGACY_BASE}",
        f"rabbit_mgmt: {RABBIT_MGMT}",
        "",
    ]

    try:
        redis = RedisClient(REDIS_HOST, REDIS_PORT)
    except Exception as e:
        print(f"FATAL: cannot connect redis {REDIS_HOST}:{REDIS_PORT}: {e}")
        sys.exit(2)
    marker_keys_before = set(scan_keys(redis, "seckill:compensated:*"))

    try:
        clear_rate_limit_keys(redis)
        # 清理上次异常中断可能残留的临时 Redis 键（仅 9001..9008 测试号段）
        stale_keys = []
        for vid in range(9001, 9009):
            stale_keys.extend([f"seckill:stock:{vid}", f"seckill:order:{vid}", f"seckill:meta:{vid}"])
        redis.cmd("DEL", *stale_keys)
        create_fixture()
        record("D4-setup", "创建临时秒杀 fixture（9001/9002/9003/9004/9006/9008）", True,
               f"9001_stock={db_stock(9001)} 9002_stock={db_stock(9002)} 9008_stock={db_stock(9008)}")

        # ---------------- 0. 登录 ----------------
        tokens = {}
        try:
            for role_key in ("student", "admin", "merchant_a"):
                tokens[role_key] = login(redis, PHONES[role_key])
            record("D4-login", "学生/管理员/商家账号经网关登录成功", True, "tokens issued")
        except Exception as e:
            record("D4-login", "学生/管理员/商家账号经网关登录成功", False, str(e))
            raise
        token_student = tokens["student"]
        token_admin = tokens["admin"]
        token_merchant = tokens["merchant_a"]

        # ====================================================================
        # S1 / G10：正常秒杀三服务链路
        # ====================================================================
        voucher_order_total_before = db_voucher_order_total()
        st, _, raw, d = seckill(token_student, 9001)
        order_s1 = d.get("data") if is_result_envelope(d) else None
        if order_s1:
            tracked_order_ids.append(order_s1)
        ok_poll = wait_until(lambda: db_deduction_count(order_s1) == 1, timeout=8.0) if order_s1 else False
        time.sleep(0.3)
        order_row = mysql_query(f"SELECT channel,status,user_id,shop_id,amount,idempotency_key FROM campus_order.tb_order WHERE id={int(order_s1 or 0)}")
        item_row = mysql_query(f"SELECT voucher_id,dish_name,price,quantity,subtotal FROM campus_order.tb_order_item WHERE order_id={int(order_s1 or 0)}")
        s1_ok = (
            st == 200 and is_result_envelope(d) and d.get("success") is True and isinstance(order_s1, int) and order_s1 > 0
            and bool(ok_poll)
            and len(order_row) == 1 and order_row[0][0] == "2" and order_row[0][1] == "10"
            and order_row[0][2] == "1010" and order_row[0][3] == "1" and order_row[0][4] == str(PRICE_MAIN)
            and order_row[0][5] == "NULL"
            and len(item_row) == 1 and item_row[0][0] == "9001" and item_row[0][1] == TITLE_MAIN
            and item_row[0][2] == str(PRICE_MAIN) and item_row[0][3] == "1" and item_row[0][4] == str(PRICE_MAIN)
            and db_stock(9001) == 9 and db_deduction_voucher_count(9001) == 1
            and redis_stock(redis, 9001) == 9 and redis.cmd("SISMEMBER", "seckill:order:9001", "1010") == 1
            and redis.cmd("EXISTS", "seckill:meta:9001") == 1
            and db_voucher_order_total() == voucher_order_total_before
            and int(scalar(f"SELECT COUNT(*) FROM campus_db.tb_voucher_order WHERE id={int(order_s1 or 0)}", "0")) == 0
        )
        record("S1/G10", "正常秒杀：返回 orderId → tb_order(channel=2)+item+deduction 各 1 条 → DB/Redis 库存 10→9，tb_voucher_order 无新增",
               s1_ok,
               f"http={st} success={(d or {}).get('success')} orderId={order_s1} orderRow={order_row} itemRow={item_row} "
               f"dbStock={db_stock(9001)} redisStock={redis_stock(redis, 9001)} "
               f"voucherOrderDelta={db_voucher_order_total() - voucher_order_total_before}")

        # S1 重复下单：同一学生再次抢同一券 → 不能重复下单，库存不再变化
        st_r, _, _, d_r = seckill(token_student, 9001)
        time.sleep(0.5)
        s1_repeat_ok = (
            st_r == 200 and is_result_envelope(d_r) and d_r.get("success") is False
            and d_r.get("errorMsg") == "不能重复下单"
            and db_stock(9001) == 9 and redis_stock(redis, 9001) == 9
            and db_deduction_voucher_count(9001) == 1
        )
        record("S1-repeat", "同一用户重复秒杀 → 返回“不能重复下单”，库存与订单数不变", s1_repeat_ok,
               f"http={st_r} errorMsg={(d_r or {}).get('errorMsg')} dbStock={db_stock(9001)} redisStock={redis_stock(redis, 9001)}")

        # S1 不存在 / 已结束 / 未开始
        st_m, _, _, d_m = seckill(token_student, 999999)
        st_e, _, _, d_e = seckill(token_student, 9003)
        st_n, _, _, d_n = seckill(token_student, 9004)
        s1_meta_ok = (
            st_m == 200 and is_result_envelope(d_m) and d_m.get("success") is False and d_m.get("errorMsg") == "优惠券不存在"
            and st_e == 200 and is_result_envelope(d_e) and d_e.get("success") is False and d_e.get("errorMsg") == "秒杀已结束"
            and st_n == 200 and is_result_envelope(d_n) and d_n.get("success") is False and d_n.get("errorMsg") == "秒杀尚未开始"
        )
        record("S1-meta", "券不存在/已结束/未开始分别被拒绝（优惠券不存在 / 秒杀已结束 / 秒杀尚未开始）", s1_meta_ok,
               f"missing={(d_m or {}).get('errorMsg')} ended={(d_e or {}).get('errorMsg')} notStarted={(d_n or {}).get('errorMsg')}")

        # ====================================================================
        # S2：Lua 并发抢（8 个不同用户抢 stock=5；不超卖 + 一人一单）
        # ====================================================================
        race_users = [(1002 + i, make_student_token(redis, 1002 + i, f"D4并发学生{i}")) for i in range(8)]
        race_results = [None] * len(race_users)
        start_barrier = threading.Barrier(len(race_users))

        def race_worker(idx, tok):
            start_barrier.wait(timeout=10)
            try:
                s, _, _, body = seckill(tok, 9002)
                race_results[idx] = (s, body)
            except Exception as e:
                race_results[idx] = (0, {"success": False, "errorMsg": "client-exception: " + str(e)})

        threads = [threading.Thread(target=race_worker, args=(i, tok)) for i, (_, tok) in enumerate(race_users)]
        for t in threads:
            t.start()
        for t in threads:
            t.join(timeout=30)
        race_orders = []
        race_errs = []
        for idx, res in enumerate(race_results):
            if not res:
                race_errs.append("no-result")
                continue
            _, body = res
            if body and body.get("success") is True and isinstance(body.get("data"), int):
                race_orders.append((idx, body["data"]))
                tracked_order_ids.append(body["data"])
            else:
                race_errs.append((body or {}).get("errorMsg"))
        all_done = wait_until(lambda: db_deduction_voucher_count(9002) == len(race_orders) and len(race_orders) > 0, timeout=10.0)
        time.sleep(0.4)
        success_count = len(race_orders)
        sold_out_count = sum(1 for e in race_errs if e == "库存不足")
        others = [e for e in race_errs if e != "库存不足"]
        db_orders_9002 = db_orders_by_voucher_count(9002)
        set_size = redis.cmd("SCARD", "seckill:order:9002")
        s2_ok = (
            success_count == 5 and sold_out_count == 3 and not others
            and redis_stock(redis, 9002) == 0 and db_stock(9002) == 0
            and redis.cmd("GET", "seckill:stock:9002") == "0"
            and set_size == 5 and db_deduction_voucher_count(9002) == 5 and db_orders_9002 == 5
        )
        # 一人一单：成功用户重复请求返回 2（不能重复下单）
        winner_tok = race_users[race_orders[0][0]][1] if race_orders else None
        repeat_msg = None
        if winner_tok:
            _, _, _, d_w = seckill(winner_tok, 9002)
            repeat_msg = (d_w or {}).get("errorMsg")
            time.sleep(0.3)
        s2_ok = s2_ok and repeat_msg == "不能重复下单" and db_stock(9002) == 0 and redis_stock(redis, 9002) == 0
        record("S2", "Lua 并发抢（8 用户并发抢 stock=5）：恰好 5 成功 3 库存不足、不超卖，一人一单重复返回“不能重复下单”",
               s2_ok,
               f"success={success_count} soldOut={sold_out_count} others={others} redisStock={redis_stock(redis, 9002)} "
               f"dbStock={db_stock(9002)} redisSetSize={set_size} dbOrders={db_orders_9002} "
               f"deductions={db_deduction_voucher_count(9002)} repeatMsg={repeat_msg}")

        # ====================================================================
        # S3：模拟 MQ 发送失败（内部故障注入端点 + X-Internal-Token）→ Redis 补偿回滚
        # ====================================================================
        h_internal = {"X-Internal-Token": INTERNAL_TOKEN, "Content-Type": "application/json"}
        st_fi_nt, _, _, d_fi_nt = http_request(SECKILL_BASE, "POST", "/internal/seckill/test/fault-injection", {}, {"sendFailure": True})
        st_fi_bad, _, _, d_fi_bad = http_request(SECKILL_BASE, "POST", "/internal/seckill/test/fault-injection",
                                                 {"X-Internal-Token": "wrong-token"}, {"sendFailure": True})
        st_fi_gw, _, _, d_fi_gw = gw("POST", "/internal/seckill/test/fault-injection", token_admin, body={"sendFailure": True})
        s3_sec_ok = (
            st_fi_nt == 401 and is_result_envelope(d_fi_nt)
            and st_fi_bad == 401 and is_result_envelope(d_fi_bad)
            and st_fi_gw == 404
        )
        record("S3-security", "故障注入内部端点：直连无/错误 X-Internal-Token → 401；经网关 → 404",
               s3_sec_ok, f"noToken={st_fi_nt} badToken={st_fi_bad} viaGateway={st_fi_gw}")

        token_fault_user = make_student_token(redis, 1098, "D4故障注入学生")
        stock_before_s3 = redis_stock(redis, 9001)
        db_stock_before_s3 = db_stock(9001)
        deductions_before_s3 = db_deduction_voucher_count(9001)
        # 打开故障注入开关
        st_on, _, raw_on, d_on = http_request(SECKILL_BASE, "POST", "/internal/seckill/test/fault-injection",
                                              h_internal, {"sendFailure": True})
        st_sec, _, raw_sec, d_sec = seckill(token_fault_user, 9001)
        time.sleep(1.2)
        stock_after_s3 = redis_stock(redis, 9001)
        fault_member = redis.cmd("SISMEMBER", "seckill:order:9001", "1098")
        db_stock_after_fail = db_stock(9001)
        deductions_after_fail = db_deduction_voucher_count(9001)
        s3_ok = (
            st_on == 200 and is_result_envelope(d_on) and d_on.get("success") is True
            and d_on.get("data", {}).get("sendFailure") is True
            and st_sec == 200 and is_result_envelope(d_sec) and d_sec.get("success") is False
            and d_sec.get("errorMsg") == "系统繁忙，请稍后重试"
            and stock_after_s3 == stock_before_s3 and fault_member == 0
            and db_stock_after_fail == db_stock_before_s3 and deductions_after_fail == deductions_before_s3
        )
        record("S3", "模拟 MQ 发送失败（故障注入）：返回“系统繁忙，请稍后重试”，Redis 库存与 seckill:order 已回滚，无已扣无单",
               s3_ok,
               f"http={st_sec} errorMsg={(d_sec or {}).get('errorMsg')} redisStock {stock_before_s3}->{stock_after_s3} "
               f"faultUserInOrderSet={fault_member} dbStock {db_stock_before_s3}->{db_stock_after_fail} "
               f"deductions {deductions_before_s3}->{deductions_after_fail}")

        # 关闭故障注入，同一用户重试应成功（证明补偿后可再次下单）
        st_off, _, _, d_off = http_request(SECKILL_BASE, "POST", "/internal/seckill/test/fault-injection",
                                           h_internal, {"sendFailure": False})
        st_retry, _, raw_retry, d_retry = seckill(token_fault_user, 9001)
        order_s3 = d_retry.get("data") if is_result_envelope(d_retry) else None
        if isinstance(order_s3, int):
            tracked_order_ids.append(order_s3)
        recovered = wait_until(lambda: db_deduction_count(order_s3) == 1, timeout=8.0) if order_s3 else False
        s3_rec_ok = (
            st_off == 200 and is_result_envelope(d_off) and d_off.get("data", {}).get("sendFailure") is False
            and st_retry == 200 and is_result_envelope(d_retry) and d_retry.get("success") is True
            and isinstance(order_s3, int) and bool(recovered)
            and redis_stock(redis, 9001) == stock_after_s3 - 1
            and db_stock(9001) == db_stock_after_fail - 1
            and db_deduction_voucher_count(9001) == deductions_after_fail + 1
        )
        record("S3-recover", "关闭故障注入后同一用户重试成功落单并扣 DB 库存；补偿标记幂等",
               s3_rec_ok,
               f"http={st_retry} orderId={order_s3} redisStock={redis_stock(redis, 9001)} dbStock={db_stock(9001)}")

        # ====================================================================
        # S4 / G11：重复消费同一消息（主队列 order.seckill.create 并发重复投递）
        # ====================================================================
        baseline_9001_db = db_stock(9001)
        dup_order_id = gen_order_id()
        tracked_order_ids.append(dup_order_id)
        msg_main = {
            "orderId": dup_order_id, "userId": 1099, "voucherId": 9001, "shopId": 1,
            "title": TITLE_MAIN, "price": PRICE_MAIN,
        }
        pub_main = [rabbit_publish("campus.order", "seckill.order.create", msg_main) for _ in range(3)]
        landed = wait_until(lambda: db_deduction_count(dup_order_id) == 1, timeout=8.0)
        time.sleep(1.2)  # 给重复消息充足时间被消费（若幂等失效会多扣库存）
        s4_order = db_order_count(dup_order_id)
        s4_item = db_item_count(dup_order_id)
        s4_deduct = db_deduction_count(dup_order_id)
        s4_stock = db_stock(9001)
        s4_order_row = mysql_query(f"SELECT channel,status,user_id,amount FROM campus_order.tb_order WHERE id={dup_order_id}")
        s4_ok = (
            all(ok for ok, _ in pub_main) and bool(landed)
            and s4_order == 1 and s4_item == 1 and s4_deduct == 1
            and s4_stock == baseline_9001_db - 1
            and len(s4_order_row) == 1 and s4_order_row[0][0] == "2" and s4_order_row[0][1] == "10"
        )
        record("S4/G11", "同一 order.seckill.create 消息并发投递 3 次：tb_order 仅 1 行、明细 1 行、扣减 1 条、DB 库存只减 1",
               s4_ok,
               f"publish={[ok for ok, _ in pub_main]} orderId={dup_order_id} orders={s4_order} items={s4_item} "
               f"deductions={s4_deduct} dbStock {baseline_9001_db}->{s4_stock}")

        # G11：catalog 消费端重复消费 catalog.seckill.deduct 事件（并发 3 份）+ 内部 HTTP 幂等
        baseline_cat = db_stock(9001)
        msg_deduct = {"orderId": dup_order_id, "voucherId": 9001}
        pub_cat = [rabbit_publish("order.events.exchange", "catalog.seckill.deduct", msg_deduct) for _ in range(3)]
        time.sleep(1.5)
        st_http_dup, _, _, d_http_dup = http_request(
            CATALOG_BASE, "POST", "/internal/catalog/seckill/deduct",
            {"X-Internal-Token": INTERNAL_TOKEN, "Content-Type": "application/json"}, msg_deduct)
        s4_cat_ok = (
            all(ok for ok, _ in pub_cat)
            and db_stock(9001) == baseline_cat
            and db_deduction_count(dup_order_id) == 1
            and st_http_dup == 200 and is_result_envelope(d_http_dup)
            and d_http_dup.get("success") is True and d_http_dup.get("data") is False
        )
        record("S4-catalog-dup/G11", "catalog 重复扣减事件并发 3 份 + 内部 HTTP 幂等重放：扣减记录仍 1 条、DB 库存不再减少（data=false）",
               s4_cat_ok,
               f"publish={[ok for ok, _ in pub_cat]} deductions={db_deduction_count(dup_order_id)} "
               f"dbStock {baseline_cat}->{db_stock(9001)} httpDup={st_http_dup} data={(d_http_dup or {}).get('data')}")

        # 额外：catalog DB 库存为 0 时内部扣减应拒绝返回 fail 且不留下扣减记录（Redis/DB 漂移保护）
        reject_order_id = gen_order_id()
        tracked_order_ids.append(reject_order_id)
        st_rej, _, _, d_rej = http_request(
            CATALOG_BASE, "POST", "/internal/catalog/seckill/deduct",
            {"X-Internal-Token": INTERNAL_TOKEN, "Content-Type": "application/json"},
            {"orderId": reject_order_id, "voucherId": 9008})
        rej_ok = (
            st_rej == 200 and is_result_envelope(d_rej) and d_rej.get("success") is False
            and "秒杀 DB 库存不足" in (d_rej.get("errorMsg") or "")
            and db_stock(9008) == 0 and db_deduction_count(reject_order_id) == 0
        )
        record("D4-catalog-reject", "catalog DB 库存为 0 时扣减被拒绝并回滚（fail 且不写 tb_seckill_deduction）",
               rej_ok, f"http={st_rej} errorMsg={(d_rej or {}).get('errorMsg')} "
                       f"denyCount={db_deduction_count(reject_order_id)} dbStock={db_stock(9008)}")

        # ====================================================================
        # S6：死信队列重试（向 seckill.dlx.exchange → order.seckill.create.dlq 投递合法消息）
        # ====================================================================
        dlq_order_id = gen_order_id()
        tracked_order_ids.append(dlq_order_id)
        dlq_stock_before = db_stock(9006)
        msg_dlq = {
            "orderId": dlq_order_id, "userId": 1099, "voucherId": 9006, "shopId": 1,
            "title": "D4-秒杀DLQ测试餐", "price": 888,
        }
        pub_dlq_ok, pub_dlq_detail = rabbit_publish("seckill.dlx.exchange", "order.seckill.create.dlq", msg_dlq)
        dlq_landed = wait_until(lambda: db_deduction_count(dlq_order_id) == 1, timeout=8.0)
        time.sleep(0.3)
        dlq_stock_after = db_stock(9006)
        dlq_queue_drained = wait_until(lambda: rabbit_queue_messages("order.seckill.create.dlq") == 0, timeout=5.0)
        s6_ok = (
            pub_dlq_ok and bool(dlq_landed)
            and db_order_count(dlq_order_id) == 1 and db_item_count(dlq_order_id) == 1
            and db_deduction_count(dlq_order_id) == 1 and dlq_stock_after == dlq_stock_before - 1
            and dlq_queue_drained is not False
        )
        # 重复投递同一条 DLQ 消息：幂等跳过，不重复扣库存
        pub_dlq_dup_ok, _ = rabbit_publish("seckill.dlx.exchange", "order.seckill.create.dlq", msg_dlq)
        time.sleep(1.2)
        s6_dup_ok = (
            pub_dlq_dup_ok and db_order_count(dlq_order_id) == 1 and db_item_count(dlq_order_id) == 1
            and db_deduction_count(dlq_order_id) == 1 and db_stock(9006) == dlq_stock_after
        )
        record("S6", "死信队列重试：order.seckill.create.dlq 消费可落单并扣 DB 库存；重复投递同一条消息幂等跳过、不丢单",
               s6_ok and s6_dup_ok,
               f"firstPublish={pub_dlq_ok} orderId={dlq_order_id} orders={db_order_count(dlq_order_id)} "
               f"deductions={db_deduction_count(dlq_order_id)} stock {dlq_stock_before}->{dlq_stock_after}->{db_stock(9006)} "
               f"dlqQueueDrained={dlq_queue_drained} dupPublish={pub_dlq_dup_ok}")

        # ====================================================================
        # S5：Lua 脚本不含 xadd / stream.orders；旧单体秒杀入口/监听器已删除
        # ====================================================================
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
        lua_files = [
            "campus-seckill-service/src/main/resources/lua/seckill.lua",
            "campus-seckill-service/src/main/resources/lua/seckill_compensate.lua",
            "campus-legacy/src/main/resources/seckill.lua",
        ]
        lua_ok = True
        lua_detail = []
        for rel in lua_files:
            p = os.path.join(repo_root, rel)
            exists = os.path.isfile(p)
            if not exists:
                lua_ok = False
                lua_detail.append(rel + "=missing")
                continue
            with open(p, "r", encoding="utf-8", errors="replace") as f:
                text = f.read().lower()
            bad = ("xadd" in text) or ("stream.orders" in text)
            if bad:
                lua_ok = False
            lua_detail.append(f"{os.path.basename(rel)}{'=BAD' if bad else '=clean'}")
        legacy_deleted = (
            not os.path.exists(os.path.join(repo_root, "campus-legacy/src/main/java/com/hmdp/controller/VoucherOrderController.java"))
            and not os.path.exists(os.path.join(repo_root, "campus-legacy/src/main/java/com/hmdp/listener/SeckillVoucherListener.java"))
        )
        record("S5", "seckill.lua / seckill_compensate.lua / legacy seckill.lua 不含 xadd 与 stream.orders；"
                     "旧单体 VoucherOrderController、SeckillVoucherListener 已删除",
               lua_ok and legacy_deleted, " ".join(lua_detail) + f" legacyDeleted={legacy_deleted}")

        # ====================================================================
        # 安全与下线验证
        # ====================================================================
        st_unauth, _, _, d_unauth = gw("POST", "/voucher-order/seckill/9001")
        record("D4-unauth", "未登录经网关秒杀 → 401", st_unauth == 401 and is_result_envelope(d_unauth),
               f"status={st_unauth}")

        st_mch, _, _, d_mch = seckill(token_merchant, 9001)
        record("D4-role", "商家角色经网关秒杀 → 403（@RequireRole(0) / 网关预检）",
               st_mch == 403 and is_result_envelope(d_mch), f"status={st_mch}")

        st_direct, _, _, d_direct = http_request(SECKILL_BASE, "POST", "/voucher-order/seckill/9001",
                                                 {"X-User-Id": "1010", "X-User-Role": "0"})
        record("D4-direct-seckill", "绕过网关直连 8084 伪造 X-User-*（无网关头）→ 401",
               st_direct == 401 and is_result_envelope(d_direct), f"status={st_direct}")

        st_cat_nt, _, _, d_cat_nt = http_request(CATALOG_BASE, "POST", "/internal/catalog/seckill/deduct", {}, {"orderId": 1, "voucherId": 1})
        st_meta_gw, _, _, d_meta_gw = gw("GET", "/internal/catalog/seckill-vouchers/9001", token_admin)
        st_ded_gw, _, _, d_ded_gw = gw("POST", "/internal/catalog/seckill/deduct", token_admin, body={"orderId": 1, "voucherId": 1})
        record("D4-internal-catalog", "catalog 内部秒杀扣减/元数据接口：无 token 直连 401；经网关访问 404",
               st_cat_nt == 401 and is_result_envelope(d_cat_nt) and st_meta_gw == 404 and st_ded_gw == 404,
               f"directNoToken={st_cat_nt} gatewayMeta={st_meta_gw} gatewayDeduct={st_ded_gw}")

        # 注意：legacy 单体使用自己的登录拦截器（取 authorization 用户 token，不是网关 X-User-* 头）。
        # 带合法学生 token 直连旧路径：若旧 VoucherOrderController 还在会返回 200/业务结果；
        # 现在已删除控制器 → 404。不带 token → LoginInterceptor 401（证明拦截器正常、不是整体放行）。
        legacy_hdrs = {"authorization": token_student}
        st_leg, _, _, d_leg = http_request(LEGACY_BASE, "POST", "/voucher-order/seckill/9001", legacy_hdrs)
        st_leg_nt, _, _, d_leg_nt = http_request(LEGACY_BASE, "POST", "/voucher-order/seckill/9001", {})
        record("D4-legacy-removed", "旧单体 legacy 8090 秒杀入口已下线：带合法学生 token 直连 → 404；不带 token → 401",
               st_leg == 404 and st_leg_nt == 401,
               f"withStudentToken={st_leg} noToken={st_leg_nt}")

    except Exception as e:
        record("D4-fatal", "验收执行异常", False, repr(e))
        import traceback
        traceback.print_exc()
    finally:
        # 复位故障注入开关（尽力而为；随后清理）
        try:
            http_request(SECKILL_BASE, "POST", "/internal/seckill/test/fault-injection",
                         {"X-Internal-Token": INTERNAL_TOKEN, "Content-Type": "application/json"},
                         {"sendFailure": False}, timeout=3)
        except Exception:
            pass
        # 清理本次测试产生的数据与 Redis 键（不触碰种子券 1/3/11 与 stream.orders）
        cleanup_fixture(redis, marker_keys_before)
        for tok in created_tokens:
            try:
                redis.cmd("DEL", "login:token:" + tok)
            except Exception:
                pass
        try:
            clear_rate_limit_keys(redis)
        except Exception:
            pass
        try:
            redis.close()
        except Exception:
            pass

    passed = sum(1 for r in results if r[2] == "PASS")
    failed = sum(1 for r in results if r[2] == "FAIL")
    skipped = sum(1 for r in results if r[2] == "SKIP")
    lines.append("== Results ==")
    for case_id, name, status, detail in results:
        lines.append(f"[{status}] {case_id} {name}" + (f" :: {detail}" if detail else ""))
    lines.append("")
    lines.append(f"SUMMARY: PASS={passed} FAIL={failed} SKIP={skipped} TOTAL={len(results)}")
    lines.append("CLEANUP: temp vouchers 9001..9008 rows/orders/deductions removed; Redis seckill:*:900* / "
                 "new seckill:compensated:* / temp login tokens / rate:gw:* removed; seed vouchers 1/3/11 untouched.")
    report_text = "\n".join(lines) + "\n"
    if args.report:
        report_dir = os.path.dirname(os.path.abspath(args.report))
        if report_dir and not os.path.isdir(report_dir):
            os.makedirs(report_dir, exist_ok=True)
        with open(args.report, "w", encoding="utf-8", newline="\n") as f:
            f.write(report_text)
        print(f"report written: {args.report}")
    print(f"SUMMARY: PASS={passed} FAIL={failed} SKIP={skipped} TOTAL={len(results)}")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
