#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Phase D5 验收脚本：admin-service BFF + 工程化收尾（§10.7 / D5 验收）。

full 模式（默认）覆盖：
  1. portal 三标签经网关同源访问：/portal/index.html 200，包含 学生/商家/管理员 三标签，
     不含旧服务直连端口（8081/8082/8083/8084/8085/8090/8000）与旧 AI 写工具/审批路径；
  2. 三角色经网关冒烟：学生 /user/me + /campus/orders/my；商家 A/B /merchant/dishes 租户隔离；
     管理员 /admin/overview 200；未登录 401 / 学生商家访问 /admin/overview 403；
  3. 内部统计接口（需 X-Internal-Token）：user/catalog/order 的 /internal/{domain}/stats
     无/错误 token 直连 401、经网关 404、正确 token 直连 200；数值与 MySQL 实表计数一致；
  4. /admin/overview 聚合正确：由 admin-service BFF 提供（含 degraded/cache/generatedAt 字段），
     聚合字段与 MySQL 实表计数一致（students/merchants/admins/stalls/dishes/onSaleDishes/orders/
     normalOrders/seckillOrders/waitingAccept/completed/cancelled/completedAmount）；
     成功结果短 TTL 缓存（第一次 refresh=true 为 MISS，第二次为 HIT）；
  5. 全链 RequestId：合法 X-Request-Id 经网关透传并回写响应头；非法值由网关替换为 UUID；
     直连 user/catalog/order/seckill/admin 带 X-Request-Id 时由公共 RequestIdFilter 写入 MDC 并回写响应头；
  6. 安全：直连 admin-service 伪造 X-User-* 无/错网关头 401；经网关访问 /internal/** 404。

degraded 模式（模拟下游宕机降级，需要先停掉某个下游服务）：
  python scripts/verify_d5.py --mode degraded --degraded-domain catalog \
      --report docs/evidence/d5_verify_degrade_report.txt
  校验 /admin/overview?refresh=true 返回 success=true + degraded=true + unavailable=[catalog]，
  已拿到的 user/order 域数据仍然返回，缺失域字段不伪造，errors 标注原因，且降级结果不写缓存。

仅使用 Python 标准库 + 系统 mysql CLI（只读计数用于比对真实统计，不写任何表）。
Redis 只清理 rate:gw:* 与本脚本自建 login:token:*，绝不 FLUSH。
用法：
  python scripts/verify_d5.py --gateway http://127.0.0.1:18080 \
      --report docs/evidence/d5_verify_report.txt
"""
import argparse
import http.client
import json
import os
import socket
import subprocess
import sys
import time
import urllib.parse
import uuid

GATEWAY_BASE = os.environ.get("GATEWAY_BASE", "http://127.0.0.1:18080").rstrip("/")
ADMIN_BASE = os.environ.get("ADMIN_BASE", "http://127.0.0.1:8085").rstrip("/")
USER_BASE = os.environ.get("USER_BASE", "http://127.0.0.1:8081").rstrip("/")
CATALOG_BASE = os.environ.get("CATALOG_BASE", "http://127.0.0.1:8082").rstrip("/")
ORDER_BASE = os.environ.get("ORDER_BASE", "http://127.0.0.1:8083").rstrip("/")
SECKILL_BASE = os.environ.get("SECKILL_BASE", "http://127.0.0.1:8084").rstrip("/")
REDIS_HOST = os.environ.get("REDIS_HOST", "127.0.0.1")
REDIS_PORT = int(os.environ.get("REDIS_PORT", "6379"))
GATEWAY_TOKEN = os.environ.get("CAMPUS_GATEWAY_TOKEN", "campus-dev-gateway-token-change-me")
INTERNAL_TOKEN = os.environ.get("CAMPUS_INTERNAL_TOKEN", "campus-dev-internal-token-change-me")

PHONES = {
    "student": os.environ.get("VERIFY_PHONE_STUDENT", "13800138002"),
    "admin": os.environ.get("VERIFY_PHONE_ADMIN", "13900000000"),
    "merchant_a": os.environ.get("VERIFY_PHONE_MERCHANT_A", "13900000001"),
    "merchant_b": os.environ.get("VERIFY_PHONE_MERCHANT_B", "13900000002"),
}

results = []
created_tokens = []
REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))


def record(case_id, name, ok, detail=""):
    status = "PASS" if ok else "FAIL"
    results.append((case_id, name, status, detail))
    line = f"[{status}] {case_id} {name}"
    if detail:
        line += f" :: {detail}"
    print(line, flush=True)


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
    """极简 RESP 客户端（只用于清理 rate:gw:* 与脚本自建 login:token:*）。"""

    def __init__(self, host, port, timeout=5):
        self.sock = socket.create_connection((host, port), timeout=timeout)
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


def scan_keys(redis, pattern):
    keys, cursor = [], "0"
    while True:
        cursor, batch = redis.cmd("SCAN", cursor, "MATCH", pattern, "COUNT", "200")
        if batch:
            keys.extend(batch)
        if cursor == "0":
            return keys


def clear_rate_limit_keys(redis):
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
    return [line.split("\t") for line in p.stdout.splitlines() if line != ""]


def scalar(sql, default=None):
    rows = mysql_query(sql)
    if not rows or not rows[0]:
        return default
    v = rows[0][0]
    return default if v == "NULL" else v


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


def fetch_internal_stats(base, domain):
    return http_request(base, "GET", f"/internal/{domain}/stats",
                        {"X-Internal-Token": INTERNAL_TOKEN, "X-Request-Id": "d5-check-" + domain[:4].ljust(4, "x") + "-0001"})


def db_expected():
    """从 MySQL 实表计算 D5 看板期望值（只读）。"""
    return {
        "students": int(scalar("SELECT COUNT(*) FROM campus_user.tb_user WHERE role=0", "0")),
        "merchants": int(scalar("SELECT COUNT(*) FROM campus_user.tb_user WHERE role=1", "0")),
        "admins": int(scalar("SELECT COUNT(*) FROM campus_user.tb_user WHERE role=2", "0")),
        "stalls": int(scalar("SELECT COUNT(*) FROM campus_catalog.tb_shop", "0")),
        "dishes": int(scalar("SELECT COUNT(*) FROM campus_catalog.tb_dish", "0")),
        "onSaleDishes": int(scalar("SELECT COUNT(*) FROM campus_catalog.tb_dish WHERE status=1", "0")),
        "vouchers": int(scalar("SELECT COUNT(*) FROM campus_catalog.tb_voucher", "0")),
        "seckillVouchers": int(scalar("SELECT COUNT(*) FROM campus_catalog.tb_seckill_voucher", "0")),
        "orders": int(scalar("SELECT COUNT(*) FROM campus_order.tb_order", "0")),
        "normalOrders": int(scalar("SELECT COUNT(*) FROM campus_order.tb_order WHERE channel=1", "0")),
        "seckillOrders": int(scalar("SELECT COUNT(*) FROM campus_order.tb_order WHERE channel=2", "0")),
        "waitingAccept": int(scalar("SELECT COUNT(*) FROM campus_order.tb_order WHERE status=10", "0")),
        "completed": int(scalar("SELECT COUNT(*) FROM campus_order.tb_order WHERE status=30", "0")),
        "cancelled": int(scalar("SELECT COUNT(*) FROM campus_order.tb_order WHERE status=40", "0")),
        "completedAmount": int(scalar("SELECT COALESCE(SUM(amount),0) FROM campus_order.tb_order WHERE status=30 AND channel IN (1,2)", "0")),
    }


def run_full(redis, report_lines):
    # ---------------- 登录 ----------------
    try:
        tokens = {}
        for role in ("student", "admin", "merchant_a", "merchant_b"):
            tokens[role] = login(redis, PHONES[role])
        record("D5-login", "学生/管理员/商家A/商家B 经网关验证码登录成功", True, "tokens issued")
    except Exception as e:
        record("D5-login", "学生/管理员/商家A/商家B 经网关验证码登录成功", False, str(e))
        raise
    t_student, t_admin, t_ma, t_mb = tokens["student"], tokens["admin"], tokens["merchant_a"], tokens["merchant_b"]

    # ---------------- 1. 新前端 portal（/portal/ 生产构建） ----------------
    st_p, _, text_p, _ = gw("GET", "/portal/index.html")
    portal_dir = os.path.join(REPO_ROOT, "campus-gateway/src/main/resources/static/portal")
    root_portal_dir = os.path.join(REPO_ROOT, "portal")

    def read_tree_bytes(root):
        files = {}
        if not os.path.isdir(root):
            return files
        for dirpath, _, filenames in os.walk(root):
            for fn in filenames:
                full = os.path.join(dirpath, fn)
                rel = os.path.relpath(full, root).replace("\\", "/")
                with open(full, "rb") as fh:
                    files[rel] = fh.read()
        return files

    portal_files = read_tree_bytes(portal_dir)
    portal_src = b"\n".join(portal_files.values()).decode("utf-8", errors="replace")
    portal_index = portal_files.get("index.html", b"").decode("utf-8", errors="replace")
    forbidden = [
        "127.0.0.1:8081", "127.0.0.1:8082", "127.0.0.1:8083",
        "127.0.0.1:8084", "127.0.0.1:8085", "127.0.0.1:8090", "127.0.0.1:8000",
        "localhost:8081", "localhost:8082", "localhost:8083",
        "localhost:8084", "localhost:8085", "localhost:8090", "localhost:8000",
        "/api/agent/approvals", "/api/agent/tools/seckill/execute",
        "/api/agent/tools/seckill/cancel", "AGENT_APPROVAL_KEY",
    ]
    found_bad = [x for x in forbidden if x in portal_src]
    root_portal_files = read_tree_bytes(root_portal_dir)
    root_synced = bool(portal_files) and portal_files == root_portal_files
    portal_ok = (
        st_p == 200
        and '<div id="app">' in text_p
        and "/portal/assets/" in text_p
        and '<div id="app">' in portal_index
        and "/portal/assets/" in portal_index
        and "/api/agent/tools/seckill/preview" in portal_src
        and "/campus/orders" in portal_src
        and "/admin/overview" in portal_src
        and "/merchant/orders" in portal_src
        and not found_bad
        and root_synced
    )
    record("D5-portal", "新前端 portal（Vue 3 生产构建，/portal/ 基路径）经网关同源托管；含学生/商家/管理员三端入口；"
                        "无旧端口直连/旧 AI 写工具/旧审批路径残留，仓库根 portal 同步",
           portal_ok, f"http={st_p} files={len(portal_files)} size={len(portal_src)} "
                      f"badTokens={found_bad} rootPortalSynced={root_synced}")

    # ---------------- 2. 三角色冒烟 + 权限边界 ----------------
    s_me, _, _, d_me = gw("GET", "/user/me", t_student)
    s_my, _, _, d_my = gw("GET", "/campus/orders/my?current=1&size=5", t_student)
    s_md_a, _, _, d_md_a = gw("GET", "/merchant/dishes?current=1&size=50", t_ma)
    s_md_b, _, _, d_md_b = gw("GET", "/merchant/dishes?current=1&size=50", t_mb)
    rows_a = (d_md_a or {}).get("data", {}).get("records", []) if isinstance(d_md_a, dict) and d_md_a.get("success") else []
    rows_b = (d_md_b or {}).get("data", {}).get("records", []) if isinstance(d_md_b, dict) and d_md_b.get("success") else []
    a_only_shop1 = bool(rows_a) and all(str(r.get("shopId")) == "1" for r in rows_a)
    b_only_shop2 = bool(rows_b) and all(str(r.get("shopId")) == "2" for r in rows_b)
    overlap = set(r.get("id") for r in rows_a) & set(r.get("id") for r in rows_b)
    smoke_ok = (
        s_me == 200 and (d_me or {}).get("success") and str((d_me or {}).get("data", {}).get("id")) == "1010"
        and s_my == 200 and (d_my or {}).get("success")
        and s_md_a == 200 and (d_md_a or {}).get("success") and a_only_shop1
        and s_md_b == 200 and (d_md_b or {}).get("success") and b_only_shop2 and not overlap
    )
    record("D5-role-smoke", "三角色经网关冒烟：学生 me/orders 正常；商家 A 只见档口1菜品、商家 B 只见档口2菜品，无交叉",
           smoke_ok, f"me={s_me} myOrders={s_my} maDishes={len(rows_a)} mbDishes={len(rows_b)} overlap={len(overlap)}")

    s_unauth, _, _, d_unauth = gw("GET", "/admin/overview")
    s_stu_adm, _, _, d_stu_adm = gw("GET", "/admin/overview", t_student)
    s_ma_adm, _, _, d_ma_adm = gw("GET", "/admin/overview", t_ma)
    record("D5-admin-auth", "权限边界：未登录 /admin/overview → 401；学生/商家 → 403（网关预检 + @RequireRole(2)）",
           s_unauth == 401 and is_result_envelope(d_unauth) and s_stu_adm == 403 and s_ma_adm == 403,
           f"unauth={s_unauth} student={s_stu_adm} merchant={s_ma_adm}")

    # ---------------- 3. 内部统计接口 ----------------
    stats = {}
    stats_ok = True
    detail = []
    for domain, base in (("user", USER_BASE), ("catalog", CATALOG_BASE), ("order", ORDER_BASE)):
        s_nt, _, _, d_nt = http_request(base, "GET", f"/internal/{domain}/stats")
        s_wr, _, _, d_wr = http_request(base, "GET", f"/internal/{domain}/stats", {"X-Internal-Token": "wrong-token"})
        s_ok, h_ok, _, d_ok = fetch_internal_stats(base, domain)
        gw_s, _, _, _ = gw("GET", f"/internal/{domain}/stats", t_admin)
        stats[domain] = (d_ok or {}).get("data") if isinstance(d_ok, dict) and d_ok.get("success") else {}
        ok = (s_nt == 401 and is_result_envelope(d_nt) and s_wr == 401 and is_result_envelope(d_wr)
              and s_ok == 200 and isinstance(d_ok, dict) and d_ok.get("success") is True
              and gw_s == 404)
        stats_ok = stats_ok and ok
        detail.append(f"{domain}(noToken={s_nt},badToken={s_wr},ok={s_ok},viaGateway={gw_s})")
    # 数值与 DB 一致
    exp = db_expected()
    user_ok = all(stats["user"].get(k) == exp[k] for k in ("students", "merchants", "admins"))
    catalog_ok = all(stats["catalog"].get(k) == exp[k] for k in ("stalls", "dishes", "onSaleDishes", "vouchers", "seckillVouchers"))
    order_ok = all(stats["order"].get(k) == exp[k] for k in ("orders", "normalOrders", "seckillOrders", "waitingAccept", "completed", "cancelled"))
    record("D5-internal-stats", "user/catalog/order /internal/{domain}/stats：无/错 token 401，经网关 404，正确 token 200；统计值与 MySQL 实表一致",
           stats_ok and user_ok and catalog_ok and order_ok,
           " ".join(detail) + f" dbMatch(user={user_ok},catalog={catalog_ok},order={order_ok}) "
           f"expected={exp}")

    # ---------------- 4. /admin/overview 聚合 + 缓存 ----------------
    t0 = time.time()
    s_o1, _, _, d_o1 = gw("GET", "/admin/overview?refresh=true", t_admin)
    elapsed1 = round((time.time() - t0) * 1000)
    data1 = (d_o1 or {}).get("data") if isinstance(d_o1, dict) and d_o1.get("success") else None
    exp = db_expected()  # 再次读取，确认无并发变化
    overview_fields_ok = bool(data1) and all(data1.get(k) == exp[k] for k in exp)
    s_o2, _, _, d_o2 = gw("GET", "/admin/overview", t_admin)
    data2 = (d_o2 or {}).get("data") if isinstance(d_o2, dict) and d_o2.get("success") else None
    overview_ok = (
        s_o1 == 200 and isinstance(data1, dict)
        and data1.get("degraded") is False and data1.get("unavailable") == []
        and data1.get("cache") == "MISS" and bool(data1.get("generatedAt"))
        and overview_fields_ok
        and s_o2 == 200 and isinstance(data2, dict)
        and data2.get("degraded") is False and data2.get("cache") == "HIT"
        and all(data2.get(k) == exp[k] for k in exp)
    )
    record("D5-overview", "admin-service BFF /admin/overview：并行聚合三域统计与 MySQL 实表一致，degraded=false，成功结果短 TTL 缓存（MISS→HIT）",
           overview_ok,
           f"http={s_o1} elapsedMs={elapsed1} degraded={data1.get('degraded') if data1 else None} "
           f"cache={data1.get('cache') if data1 else None}->{data2.get('cache') if data2 else None} "
           f"mismatch={[k for k in exp if not data1 or data1.get(k) != exp[k]] if data1 else 'no-data'} "
           f"generatedAt={data1.get('generatedAt') if data1 else None}")

    # ---------------- 5. RequestId 全链 ----------------
    req_id = "d5req-" + uuid.uuid4().hex[:12]
    s_r1, h_r1, _, _ = gw("GET", "/admin/overview?refresh=true", t_admin, headers={"X-Request-Id": req_id})
    s_r2, h_r2, _, _ = gw("GET", "/admin/overview?refresh=true", t_admin, headers={"X-Request-Id": "bad id!"})
    bad_echo = h_r2.get("x-request-id")
    # 直连各服务验证公共 RequestIdFilter（带合法网关头/内部令牌，同时验证响应头回写）
    direct_headers = [
        ("user", USER_BASE, "/internal/user/stats", {"X-Internal-Token": INTERNAL_TOKEN}),
        ("catalog", CATALOG_BASE, "/internal/catalog/stats", {"X-Internal-Token": INTERNAL_TOKEN}),
        ("order", ORDER_BASE, "/internal/order/stats", {"X-Internal-Token": INTERNAL_TOKEN}),
        ("admin", ADMIN_BASE, "/admin/overview?refresh=true",
         {"X-Gateway-Token": GATEWAY_TOKEN, "X-User-Id": "1011", "X-User-Role": "2", "X-User-Name": "admin"}),
        ("seckill", SECKILL_BASE, "/voucher-order/seckill/999999",
         {"X-Gateway-Token": GATEWAY_TOKEN, "X-User-Id": "1010", "X-User-Role": "0", "X-User-Name": "stu"}),
    ]
    direct_ok = True
    direct_detail = []
    for name, base, path, hdrs in direct_headers:
        rid = "d5svc-" + name[:3] + "-" + uuid.uuid4().hex[:10]
        h = dict(hdrs)
        h["X-Request-Id"] = rid
        st, resp_h, _, _ = http_request(base, "GET" if name != "seckill" else "POST", path, h)
        ok = resp_h.get("x-request-id") == rid
        direct_ok = direct_ok and ok
        direct_detail.append(f"{name}:{ok}(http={st})")
    record("D5-request-id", "全链 RequestId：合法值经网关透传并回写响应头；非法值由网关替换为 UUID；"
                             "user/catalog/order/seckill/admin 公共 RequestIdFilter 均回写相同 X-Request-Id",
           s_r1 == 200 and h_r1.get("x-request-id") == req_id
           and h_r2.get("x-request-id") != "bad id!" and len(bad_echo or "") == 36
           and direct_ok,
           f"gatewayEcho={h_r1.get('x-request-id') == req_id} badReplaced={len(bad_echo or '') == 36} {' '.join(direct_detail)}")

    # ---------------- 6. admin-service 安全 ----------------
    s_a1, _, _, d_a1 = http_request(ADMIN_BASE, "GET", "/admin/overview", {"X-User-Id": "1011", "X-User-Role": "2"})
    s_a2, _, _, d_a2 = http_request(ADMIN_BASE, "GET", "/admin/overview",
                                    {"X-Gateway-Token": "wrong-token", "X-User-Id": "1011", "X-User-Role": "2"})
    record("D5-admin-security", "绕过网关直连 admin-service 伪造 X-User-*(管理员) 无/错网关头 → 401",
           s_a1 == 401 and is_result_envelope(d_a1) and s_a2 == 401 and is_result_envelope(d_a2),
           f"noGatewayToken={s_a1} wrongGatewayToken={s_a2}")


def run_degraded(redis, domain):
    token_admin = login(redis, PHONES["admin"])
    s1, _, _, d1 = gw("GET", "/admin/overview?refresh=true", token_admin)
    data1 = (d1 or {}).get("data") if isinstance(d1, dict) and d1.get("success") else None
    other_ok = True
    partial_detail = []
    if domain == "catalog":
        other_ok = bool(data1) and data1.get("students") is not None and data1.get("orders") is not None \
                   and data1.get("stalls") is None and data1.get("dishes") is None
        partial_detail.append("user/order fields present, catalog fields absent")
    elif domain == "order":
        other_ok = bool(data1) and data1.get("students") is not None and data1.get("stalls") is not None \
                   and data1.get("orders") is None and data1.get("completedAmount") is None
        partial_detail.append("user/catalog fields present, order fields absent")
    elif domain == "user":
        other_ok = bool(data1) and data1.get("stalls") is not None and data1.get("orders") is not None \
                   and data1.get("students") is None and data1.get("merchants") is None
        partial_detail.append("catalog/order fields present, user fields absent")
    degraded_ok = (
        s1 == 200 and isinstance(data1, dict)
        and data1.get("degraded") is True
        and domain in (data1.get("unavailable") or [])
        and data1.get("cache") == "MISS"
        and isinstance(data1.get("errors"), dict) and domain in data1.get("errors")
        and other_ok
    )
    # 降级结果不缓存：再次请求仍是 MISS / degraded（而不是命中上次成功或失败的缓存）
    s2, _, _, d2 = gw("GET", "/admin/overview", token_admin)
    data2 = (d2 or {}).get("data") if isinstance(d2, dict) and d2.get("success") else None
    not_cached_ok = (
        s2 == 200 and isinstance(data2, dict)
        and data2.get("degraded") is True and data2.get("cache") == "MISS"
        and domain in (data2.get("unavailable") or [])
    )
    record("D5-degrade-" + domain,
           f"下游 {domain} 宕机/不可达时 /admin/overview 部分降级：success=true + degraded=true + unavailable=[{domain}]，"
           f"其余域数据正常返回、缺失域不伪造、errors 标注原因",
           degraded_ok,
           f"http={s1} degraded={data1.get('degraded') if data1 else None} "
           f"unavailable={data1.get('unavailable') if data1 else None} "
           f"errors={data1.get('errors') if data1 else None} {'; '.join(partial_detail)}")
    record("D5-degrade-not-cached",
           "降级结果不写入短 TTL 缓存（连续两次请求均为 cache=MISS 且 degraded=true），下游恢复后下一次请求可立即恢复完整数据",
           not_cached_ok,
           f"http={s2} cache={data2.get('cache') if data2 else None} unavailable={data2.get('unavailable') if data2 else None}")


def main():
    global GATEWAY_BASE, ADMIN_BASE, USER_BASE, CATALOG_BASE, ORDER_BASE, SECKILL_BASE
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", default="")
    parser.add_argument("--gateway", default=GATEWAY_BASE)
    parser.add_argument("--admin", default=ADMIN_BASE)
    parser.add_argument("--user", default=USER_BASE)
    parser.add_argument("--catalog", default=CATALOG_BASE)
    parser.add_argument("--order", default=ORDER_BASE)
    parser.add_argument("--seckill", default=SECKILL_BASE)
    parser.add_argument("--mode", choices=["full", "degraded"], default="full")
    parser.add_argument("--degraded-domain", choices=["user", "catalog", "order"], default="catalog")
    args = parser.parse_args()
    GATEWAY_BASE = args.gateway.rstrip("/")
    ADMIN_BASE = args.admin.rstrip("/")
    USER_BASE = args.user.rstrip("/")
    CATALOG_BASE = args.catalog.rstrip("/")
    ORDER_BASE = args.order.rstrip("/")
    SECKILL_BASE = args.seckill.rstrip("/")

    lines = [
        "Phase D5 verification report",
        "time: " + time.strftime("%Y-%m-%d %H:%M:%S"),
        "mode: " + args.mode + (f" (outage domain: {args.degraded_domain})" if args.mode == "degraded" else ""),
        f"gateway: {GATEWAY_BASE}",
        f"admin:   {ADMIN_BASE}",
        f"user:    {USER_BASE}",
        f"catalog: {CATALOG_BASE}",
        f"order:   {ORDER_BASE}",
        f"seckill: {SECKILL_BASE}",
        "",
    ]

    try:
        redis = RedisClient(REDIS_HOST, REDIS_PORT)
    except Exception as e:
        print(f"FATAL: cannot connect redis {REDIS_HOST}:{REDIS_PORT}: {e}")
        sys.exit(2)

    try:
        clear_rate_limit_keys(redis)
        if args.mode == "degraded":
            run_degraded(redis, args.degraded_domain)
        else:
            run_full(redis, lines)
    except Exception as e:
        record("D5-fatal", "验收执行异常", False, repr(e))
        import traceback
        traceback.print_exc()
    finally:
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
    lines.append("CLEANUP: read-only DB stats checks; only rate:gw:* and script-created login:token:* removed; no FLUSH, no fixture rows created.")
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
