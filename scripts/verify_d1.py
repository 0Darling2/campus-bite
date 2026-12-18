#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Phase D1 验收脚本：网关接入 + 安全底座（T1–T11 / G1–G6 中 D1 适用项）。

用法：
    python scripts/verify_d1.py
    GATEWAY_BASE=http://127.0.0.1:18080 python scripts/verify_d1.py --report docs/evidence/d1_verify_report.txt

环境变量：
    GATEWAY_BASE    网关地址，默认 http://127.0.0.1:8080
    LEGACY_BASE     旧单体直连地址（纵深防御/绕过网关用例），默认 http://127.0.0.1:8090
    REDIS_HOST      Redis 主机，默认 127.0.0.1
    REDIS_PORT      Redis 端口，默认 6379
    VERIFY_PHONE_STUDENT / ADMIN / MERCHANT_A / MERCHANT_B  测试账号手机号（有默认值）

仅使用 Python 标准库。Redis 清理只针对 rate:gw:* 前缀以及脚本自己创建的 login:token:*，绝不 FLUSH。
"""
import argparse
import http.client
import json
import os
import socket
import sys
import time
import urllib.parse
import uuid

GATEWAY_BASE = os.environ.get("GATEWAY_BASE", "http://127.0.0.1:8080").rstrip("/")
LEGACY_BASE = os.environ.get("LEGACY_BASE", "http://127.0.0.1:8090").rstrip("/")
REDIS_HOST = os.environ.get("REDIS_HOST", "127.0.0.1")
REDIS_PORT = int(os.environ.get("REDIS_PORT", "6379"))

PHONES = {
    "student": os.environ.get("VERIFY_PHONE_STUDENT", "13800138002"),
    "admin": os.environ.get("VERIFY_PHONE_ADMIN", "13900000000"),
    "merchant_a": os.environ.get("VERIFY_PHONE_MERCHANT_A", "13900000001"),
    "merchant_b": os.environ.get("VERIFY_PHONE_MERCHANT_B", "13900000002"),
}

results = []
created_tokens = []
temp_dish_ids = []  # (token, dish_id)


def record(case_id, name, ok, detail=""):
    status = "PASS" if ok else "FAIL"
    results.append((case_id, name, status, detail))
    line = f"[{status}] {case_id} {name}"
    if detail:
        line += f" :: {detail}"
    print(line, flush=True)


def skip(case_id, name, detail=""):
    results.append((case_id, name, "SKIP", detail))
    line = f"[SKIP] {case_id} {name}"
    if detail:
        line += f" :: {detail}"
    print(line, flush=True)


# ----------------------------------------------------------------------------
# HTTP / Redis 基础工具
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


def gw(method, path, token=None, headers=None, body=None):
    h = dict(headers or {})
    if token:
        h["authorization"] = token
    return http_request(GATEWAY_BASE, method, path, h, body)


class RedisClient:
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
            data = self.fp.read(n + 2)[:-2]
            return data.decode("utf-8", "replace")
        if prefix == b"*":
            n = int(rest)
            if n < 0:
                return None
            return [self._read() for _ in range(n)]
        raise RuntimeError("unexpected RESP response: " + repr(line))


def clear_rate_limit_keys(redis):
    cursor = "0"
    deleted = 0
    while True:
        cursor, keys = redis.cmd("SCAN", cursor, "MATCH", "rate:gw:*", "COUNT", "200")
        if keys:
            deleted += redis.cmd("DEL", *keys)
        if cursor == "0":
            break
    return deleted


def login(redis, phone):
    """走网关完成 dev 验证码登录，返回 token。"""
    status, _, text, data = gw("POST", "/user/code?phone=" + phone)
    if status != 200 or not data or not data.get("success"):
        raise RuntimeError(f"send code failed phone={phone} status={status} body={text[:200]}")
    code = data.get("data")
    if not code or len(str(code)) != 6:
        raise RuntimeError(
            f"dev verification code not returned (check campus.dev.return-code=true): {text[:200]}")
    status, _, text, data = gw("POST", "/user/login", body={"phone": phone, "code": str(code)})
    if status != 200 or not data or not data.get("success") or not data.get("data"):
        raise RuntimeError(f"login failed phone={phone} status={status} body={text[:200]}")
    token = data["data"]
    created_tokens.append(token)
    return token


def is_result_envelope(data):
    return isinstance(data, dict) and "success" in data and "errorMsg" in data and "data" in data


def list_from_admin_dishes(data):
    """admin/dishes 返回 Result<data=List<Map>>。"""
    payload = data.get("data") if isinstance(data, dict) else None
    if isinstance(payload, list):
        return payload
    if isinstance(payload, dict) and isinstance(payload.get("records"), list):
        return payload["records"]
    return []


def records_from_page(data):
    payload = data.get("data") if isinstance(data, dict) else None
    if isinstance(payload, list):
        return payload
    if isinstance(payload, dict) and isinstance(payload.get("records"), list):
        return payload["records"]
    return []


# ----------------------------------------------------------------------------
# 主流程
# ----------------------------------------------------------------------------
def main():
    global GATEWAY_BASE, LEGACY_BASE
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", default="")
    parser.add_argument("--gateway", default=GATEWAY_BASE)
    parser.add_argument("--legacy", default=LEGACY_BASE)
    args = parser.parse_args()
    GATEWAY_BASE = args.gateway.rstrip("/")
    LEGACY_BASE = args.legacy.rstrip("/")

    lines = []
    lines.append("Phase D1 verification report")
    lines.append("time: " + time.strftime("%Y-%m-%d %H:%M:%S"))
    lines.append(f"gateway: {GATEWAY_BASE}")
    lines.append(f"legacy:  {LEGACY_BASE}")
    lines.append("")

    try:
        redis = RedisClient(REDIS_HOST, REDIS_PORT)
    except Exception as e:
        print(f"FATAL: cannot connect redis {REDIS_HOST}:{REDIS_PORT}: {e}")
        sys.exit(2)

    try:
        # 清理上次残留的限流键（仅限 rate:gw:* 与遗留测试 token）
        try:
            clear_rate_limit_keys(redis)
        except Exception as e:
            print(f"WARN: clear rate keys failed: {e}")

        # ---------------- Portal / 静态资源 ----------------
        status, headers, _, _ = http_request(GATEWAY_BASE, "GET", "/")
        record("G1-portal-root", "GET / 302 -> /portal/index.html",
               status == 302 and headers.get("location", "").endswith("/portal/index.html"),
               f"status={status} location={headers.get('location')}")

        status, headers, _, _ = http_request(GATEWAY_BASE, "GET", "/portal/")
        record("G1-portal-slash", "GET /portal/ 302 -> /portal/index.html",
               status == 302 and headers.get("location", "").endswith("/portal/index.html"),
               f"status={status} location={headers.get('location')}")

        status, headers, text, _ = http_request(GATEWAY_BASE, "GET", "/portal/index.html")
        record("G1-portal-index", "GET /portal/index.html 200",
               status == 200 and "<html" in text.lower(), f"status={status} len={len(text)}")

        # ---------------- 登录与 G1 路由 ----------------
        tokens = {}
        try:
            for role_key in ("student", "admin", "merchant_a", "merchant_b"):
                tokens[role_key] = login(redis, PHONES[role_key])
            record("G1-login", "4 个角色账号经网关验证码登录成功", True, "tokens issued")
        except Exception as e:
            record("G1-login", "4 个角色账号经网关验证码登录成功", False, str(e))
            raise

        token_student = tokens["student"]
        token_admin = tokens["admin"]
        token_ma = tokens["merchant_a"]
        token_mb = tokens["merchant_b"]

        status, headers, _, data = gw("POST", "/user/code?phone=" + PHONES["student"])
        # 注意：这会消耗该手机号验证码限流次数（1/5）
        check_reqid = bool(headers.get("x-request-id")) and len(headers.get("x-request-id", "")) >= 8
        record("G1-request-id", "网关响应包含 X-Request-Id", status == 200 and check_reqid,
               f"status={status} X-Request-Id={headers.get('x-request-id')}")

        status, headers, _, data = gw("GET", "/campus/categories",
                                      headers={"X-Request-Id": "req-d1-custom-0001"})
        record("G1-route-campus", "GET /campus/categories 经网关匿名可读且透传合法 X-Request-Id",
               status == 200 and data and data.get("success") and
               headers.get("x-request-id") == "req-d1-custom-0001",
               f"status={status} reqId={headers.get('x-request-id')}")

        status, headers, _, data = gw("GET", "/user/me", token_student)
        ok = status == 200 and data and data.get("success") and data.get("data", {}).get("id") == 1010
        record("G1-route-user", "GET /user/me (student token) 返回 id=1010",
               ok, f"status={status} data={data}")

        status, headers, _, data = gw("GET", "/voucher/list/1")
        record("G1-route-voucher", "GET /voucher/list/1 经网关匿名可读",
               status == 200 and is_result_envelope(data), f"status={status}")

        status, headers, _, data = gw("GET", "/api/agent/tools/stalls?keyword=", token_student)
        record("G1-route-agent-tools", "GET /api/agent/tools/stalls 经网关到 legacy agent 工具",
               status == 200 and is_result_envelope(data), f"status={status}")

        # ---------------- G2 / T8 匿名访问与 401 ----------------
        protected = [
            ("GET", "/merchant/dishes"),
            ("GET", "/admin/dishes"),
            ("GET", "/campus/orders"),
            ("POST", "/campus/orders"),
            ("GET", "/user/me"),
        ]
        for method, path in protected:
            body = {} if method == "POST" else None
            status, _, text, data = gw(method, path, body=body)
            ok = status == 401 and is_result_envelope(data) and data.get("success") is False
            record("G2-401", f"无 token {method} {path} -> 401 Result 包络", ok,
                   f"status={status} body={text[:120]}")

        status, _, text, data = gw("GET", "/user/me", token="not-a-real-token")
        record("G2-401-badtoken", "伪造 token GET /user/me -> 401",
               status == 401 and is_result_envelope(data), f"status={status}")

        # logout 立即失效
        tmp_token = login(redis, PHONES["student"])
        s1, _, _, d1 = gw("GET", "/user/me", tmp_token)
        s2, _, _, d2 = gw("POST", "/user/logout", tmp_token)
        s3, _, _, d3 = gw("GET", "/user/me", tmp_token)
        record("G2-logout", "logout 后旧 token 下一请求立即 401",
               s1 == 200 and s2 == 200 and d2 and d2.get("success") is True and
               s3 == 401 and is_result_envelope(d3),
               f"me={s1} logout={s2} me-after={s3}")

        # ---------------- T1 / T2 / T5 / T6 / T7 ----------------
        # 管理员全量菜品（T7 + 取商家 B 菜品）
        status, _, text, admin_dishes_resp = gw("GET", "/admin/dishes", token_admin)
        rows = list_from_admin_dishes(admin_dishes_resp or {})
        shop_ids = {str(r.get("shop_id", r.get("shopId"))) for r in rows}
        t7_ok = (status == 200 and admin_dishes_resp and admin_dishes_resp.get("success")
                 and len(rows) == 48 and all("shop_id" in r for r in rows))
        record("T7", "管理员 GET /admin/dishes 返回 48 道全量菜品且每行带 shop_id",
               t7_ok, f"status={status} rows={len(rows)} shop_ids_contains_1_2={('1' in shop_ids, '2' in shop_ids)}")
        extra_shop_dishes = [r for r in rows if str(r.get("shop_id")) not in ("1", "2")]
        shop2_dish = next((r for r in rows if str(r.get("shop_id")) == "2"), None)

        # T1
        status, _, text, resp = gw("GET", "/merchant/dishes?size=100", token_ma)
        recs = records_from_page(resp or {})
        ok = (status == 200 and resp and resp.get("success") and len(recs) == 3
              and all(str(d.get("shopId", d.get("shop_id"))) == "1" for d in recs))
        record("T1", "商家 A GET /merchant/dishes 仅返回自己档口 3 道菜 (shopId=1)",
               ok, f"status={status} count={len(recs)} shopIds={[d.get('shopId', d.get('shop_id')) for d in recs]}")

        # T2 / T3 需要商家 B 的菜品
        if shop2_dish is None:
            record("T2", "商家 A 查商家 B 菜品 -> 菜品不存在或不属于当前档口", False, "未在 /admin/dishes 找到 shop_id=2 菜品")
            record("T3", "商家 A 改/删商家 B 菜品失败且 DB 未变化", False, "未在 /admin/dishes 找到 shop_id=2 菜品")
        else:
            sid = shop2_dish["id"]
            orig_name = shop2_dish.get("name")
            status, _, text, resp = gw("GET", f"/merchant/dishes/{sid}", token_ma)
            ok = (status in (200, 404) and resp and resp.get("success") is False
                  and "不存在" in (resp.get("errorMsg") or ""))
            record("T2", f"商家 A GET /merchant/dishes/{sid}(商家B) -> success=false 菜品不存在",
                   ok, f"status={status} body={text[:140]}")
            s_put, _, _, r_put = gw("PUT", f"/merchant/dishes/{sid}", token_ma,
                                    body={"name": "HACKED-BY-A", "price": 1, "categoryId": 1})
            s_del, _, _, r_del = gw("DELETE", f"/merchant/dishes/{sid}", token_ma)
            s_admin, _, _, r_admin = gw("GET", "/admin/dishes", token_admin)
            after_rows = list_from_admin_dishes(r_admin or {})
            after = next((r for r in after_rows if r.get("id") == sid), None)
            unchanged = after is not None and after.get("name") == orig_name
            ok = ((r_put is None or r_put.get("success") is False)
                  and (r_del is None or r_del.get("success") is False) and unchanged)
            record("T3", f"商家 A PUT/DELETE /merchant/dishes/{sid}(商家B) 失败且 DB 未变化",
                   ok, f"put_status={s_put} put={r_put} del_status={s_del} del={r_del} unchanged={unchanged}")

        # T4 新增菜品强制 shopId=当前商家
        dish_name = "D1验收临时菜品-" + uuid.uuid4().hex[:8]
        status, _, text, resp = gw("POST", "/merchant/dishes", token_ma, body={
            "name": dish_name, "price": 999, "categoryId": 1, "shopId": 2,
            "status": 1, "stock": 5, "description": "verify_d1 temp",
        })
        new_id = resp.get("data") if isinstance(resp, dict) else None
        if status == 200 and resp and resp.get("success") and new_id is not None:
            temp_dish_ids.append((token_ma, new_id))
            s2, _, _, d_detail = gw("GET", f"/merchant/dishes/{new_id}", token_ma)
            detail = (d_detail or {}).get("data") or {}
            shop_val = detail.get("shopId", detail.get("shop_id"))
            ok = s2 == 200 and str(shop_val) == "1" and detail.get("name") == dish_name
            record("T4", "商家 A POST /merchant/dishes 带 shopId=2 被强制覆盖为 shop_id=1",
                   ok, f"id={new_id} shopId={shop_val}")
        else:
            record("T4", "商家 A POST /merchant/dishes 带 shopId=2 被强制覆盖为 shop_id=1",
                   False, f"status={status} body={text[:200]}")

        # T5
        status, _, text, data = gw("GET", "/merchant/dishes", token_student)
        record("T5", "学生 token 调 /merchant/dishes -> 403",
               status == 403 and is_result_envelope(data), f"status={status} body={text[:120]}")

        # T6
        s_a, _, _, _ = gw("GET", "/admin/dishes", token_ma)
        s_b, _, _, _ = gw("POST", "/admin/merchants/bind", token_ma, body={"phone": PHONES["student"], "shopId": 1})
        record("T6", "商家 token 调 /admin/dishes、/admin/merchants/bind -> 403",
               s_a == 403 and s_b == 403, f"dishes={s_a} bind={s_b}")

        # ---------------- T11 旧 token 无 role 按学生处理 ----------------
        legacy_token = "legacy" + uuid.uuid4().hex
        legacy_key = "login:token:" + legacy_token
        redis.cmd("HSET", legacy_key, "id", "1010", "nickName", "旧token学生", "icon", "")
        redis.cmd("EXPIRE", legacy_key, 600)
        created_tokens.append(legacy_token)
        s_me, _, _, d_me = gw("GET", "/user/me", legacy_token)
        s_mer, _, _, _ = gw("GET", "/merchant/dishes", legacy_token)
        s_adm, _, _, _ = gw("GET", "/admin/dishes", legacy_token)
        s_ord, _, _, _ = gw("GET", "/campus/orders", legacy_token)
        ok = (s_me == 200 and d_me and d_me.get("success")
              and s_mer == 403 and s_adm == 403 and s_ord != 403)
        record("T11", "旧 token(无 role) 按学生处理：/merchant、/admin -> 403",
               ok, f"me={s_me} merchant={s_mer} admin={s_adm} orders={s_ord}")

        # ---------------- G3 下游纵深防御（绕过网关直连 legacy） ----------------
        # 直连 legacy 用学生 token 调 /merchant/dishes：旧 RefreshTokenInterceptor 校验 token 后 RoleAuthInterceptor 应 403
        s_leg_mer, _, text_leg, d_leg = http_request(
            LEGACY_BASE, "GET", "/merchant/dishes", {"authorization": token_student})
        # 网关层学生访问 /merchant/dishes 同样是 403
        record("G3-downstream-role", "绕过网关直连 legacy：学生 token 调 /merchant/dishes -> 403（下游 @RoleAuth 兜底）",
               s_leg_mer == 403 and is_result_envelope(d_leg),
               f"status={s_leg_mer} body={text_leg[:120]}")
        s_leg_admin, _, _, _ = http_request(
            LEGACY_BASE, "GET", "/admin/dishes", {"authorization": token_ma})
        record("G3-downstream-admin", "绕过网关直连 legacy：商家 token 调 /admin/dishes -> 403",
               s_leg_admin == 403, f"status={s_leg_admin}")

        # ---------------- G4 伪造身份头 ----------------
        forged = {
            "X-User-Id": "999999",
            "X-User-Role": "2",
            "X-User-Shop-Id": "2",
            "X-Gateway-Token": "forged-token",
            "X-Internal-Token": "forged-internal",
        }
        s_forge_me, _, _, d_forge_me = gw("GET", "/user/me", token_student, headers=forged)
        real = (d_forge_me or {}).get("data") or {}
        s_forge_mer, _, _, _ = gw("GET", "/merchant/dishes", token_student, headers=forged)
        s_forge_anon, _, _, _ = gw("GET", "/merchant/dishes", headers=forged)
        ok = (s_forge_me == 200 and real.get("id") == 1010 and real.get("role") == 0
              and s_forge_mer == 403 and s_forge_anon == 401)
        record("G4", "伪造 X-User-*/X-Gateway-Token：按真实 Redis 身份处理，不提权",
               ok, f"me_status={s_forge_me} id={real.get('id')} role={real.get('role')} "
                   f"merchant_with_student={s_forge_mer} anon_with_forged_headers={s_forge_anon}")

        # ---------------- G5 /internal 外部不可达 + 直连无 token ----------------
        status, _, text, data = gw("GET", "/internal/catalog/test", token_admin)
        record("G5-internal", "经网关访问 /internal/catalog/test -> 404 JSON",
               status == 404 and is_result_envelope(data), f"status={status} body={text[:120]}")
        status, _, _, data = http_request(LEGACY_BASE, "GET", "/admin/dishes", {
            "X-User-Id": "1011", "X-User-Role": "2", "X-User-Shop-Id": ""})
        record("G5-direct-legacy", "绕过网关直连 legacy 带伪造 X-User-* 无 token -> 401",
               status == 401, f"status={status}")

        # ---------------- G6 限流 ----------------
        try:
            clear_rate_limit_keys(redis)
        except Exception:
            pass

        # 验证码：5/60s/(phone+ip)，当前 student 手机号已用 1 次，换独立手机号
        rl_phone = "13700000001"
        code_status = []
        for _ in range(6):
            s, h, _, _ = gw("POST", f"/user/code?phone={rl_phone}")
            code_status.append((s, h))
        sixth_status, sixth_headers = code_status[-1]
        # 清理掉该手机号可能写入的 dev 验证码 key（不影响业务）
        try:
            redis.cmd("DEL", "login:code:" + rl_phone)
        except Exception:
            pass
        first5_ok = all(s == 200 for s, _ in code_status[:5])
        ok = (first5_ok and sixth_status == 429 and "retry-after" in sixth_headers)
        record("G6-rate-code", "验证码限流 5/60s：前 5 次 200，第 6 次 429 + Retry-After",
               ok, f"statuses={[s for s, _ in code_status]} retry_after={sixth_headers.get('retry-after')}")

        # 登录：10/60s/ip（清掉限流键后）
        clear_rate_limit_keys(redis)
        login_status = []
        for _ in range(11):
            s, h, _, _ = gw("POST", "/user/login", body={"phone": "13700000002", "code": "000000"})
            login_status.append((s, h))
        last_status, last_headers = login_status[-1]
        ok = (all(s in (200, 400, 401) for s, _ in login_status[:10]) and
              last_status == 429 and "retry-after" in last_headers)
        record("G6-rate-login", "登录限流 10/60s：前 10 次非 429，第 11 次 429 + Retry-After",
               ok, f"statuses={[s for s, _ in login_status]} retry_after={last_headers.get('retry-after')}")

        # 秒杀：5/1s/用户（不存在券 id，避免业务副作用；只计网关限流）
        clear_rate_limit_keys(redis)
        seckill_status = []
        for _ in range(6):
            s, h, _, _ = gw("POST", "/voucher-order/seckill/999999", token_student)
            seckill_status.append((s, h))
        last_status, last_headers = seckill_status[-1]
        first5_not429 = all(s != 429 for s, _ in seckill_status[:5])
        ok = first5_not429 and last_status == 429 and "retry-after" in last_headers
        record("G6-rate-seckill", "秒杀限流 5/1s/用户：第 6 次 429 + Retry-After",
               ok, f"statuses={[s for s, _ in seckill_status]} retry_after={last_headers.get('retry-after')}")

        # 下单：20/60s/用户（非法/空 body，仅触发网关限流，不写业务数据）
        clear_rate_limit_keys(redis)
        order_status = []
        for _ in range(21):
            s, h, _, _ = gw("POST", "/campus/orders", token_student, body={})
            order_status.append((s, h))
        last_status, last_headers = order_status[-1]
        ok = all(s != 429 for s, _ in order_status[:20]) and last_status == 429 and "retry-after" in last_headers
        record("G6-rate-order", "下单限流 20/60s/用户：第 21 次 429 + Retry-After",
               ok, f"statuses={[s for s, _ in order_status]} retry_after={last_headers.get('retry-after')}")

        # ---------------- CORS ----------------
        s, h, _, _ = gw("OPTIONS", "/user/code", headers={
            "Origin": "http://localhost:8080",
            "Access-Control-Request-Method": "POST",
            "Access-Control-Request-Headers": "content-type,authorization",
        })
        ok = (s in (200, 204) and
              h.get("access-control-allow-origin") in ("http://localhost:8080", "*") and
              h.get("access-control-allow-credentials") == "true")
        record("G6-cors-allow", "CORS 预检：允许 http://localhost:8080 且 Allow-Credentials=true",
               ok, f"status={s} ACAO={h.get('access-control-allow-origin')} "
                   f"ACAC={h.get('access-control-allow-credentials')}")

        s, h, _, _ = gw("OPTIONS", "/user/code", headers={
            "Origin": "http://evil.example.com",
            "Access-Control-Request-Method": "POST",
        })
        ok = h.get("access-control-allow-origin") is None
        record("G6-cors-deny", "CORS 预检：非白名单 Origin 不返回 Access-Control-Allow-Origin",
               ok, f"status={s} ACAO={h.get('access-control-allow-origin')}")

        # ---------------- 统一异常 / 参数校验原型 ----------------
        s, h, text, data = gw("POST", "/user/code?phone=bad-phone")
        record("D1-error-envelope", "参数错误响应保持 Result 包络且不泄露堆栈",
               s == 200 and is_result_envelope(data) and "Exception" not in text,
               f"status={s} body={text[:120]}")

        # ---------------- T10 说明 ----------------
        skip("T10", "TenantContext=NONE 访问租户表抛 TenantContextMissingException",
             "由 JUnit 单测 MybatisConfigTest.tenantTableFailsClosedWhenContextNone 覆盖（无外部触发入口）")

        # T9 属 Phase D2/P2
        skip("T9", "商家 GET /merchant/orders 仅见自己档口订单", "P2/D2 引入，D1 无该接口")

    except Exception as e:
        record("FATAL", "验收脚本异常中止", False, repr(e))
    finally:
        # 清理临时菜品
        for tok, dish_id in temp_dish_ids:
            try:
                gw("DELETE", f"/merchant/dishes/{dish_id}", tok)
            except Exception as e:
                print(f"WARN: cleanup dish {dish_id} failed: {e}", file=sys.stderr)
        # 清理脚本创建的 login:token:* 与遗留限流键（仅限本脚本产生的键）
        for tok in created_tokens:
            try:
                redis.cmd("DEL", "login:token:" + tok)
            except Exception:
                pass
        try:
            clear_rate_limit_keys(redis)
        except Exception:
            pass
        redis.close()

    passed = sum(1 for _, _, st, _ in results if st == "PASS")
    failed = sum(1 for _, _, st, _ in results if st == "FAIL")
    skipped = sum(1 for _, _, st, _ in results if st == "SKIP")

    lines.append(f"summary: PASS={passed} FAIL={failed} SKIP={skipped} TOTAL={len(results)}")
    lines.append("")
    for cid, name, st, detail in results:
        lines.append(f"[{st}] {cid} {name} :: {detail}")
    report_text = "\n".join(lines) + "\n"

    if args.report:
        os.makedirs(os.path.dirname(os.path.abspath(args.report)), exist_ok=True)
        with open(args.report, "w", encoding="utf-8") as f:
            f.write(report_text)
        print(f"report written: {args.report}")

    print(f"\nSUMMARY: PASS={passed} FAIL={failed} SKIP={skipped} TOTAL={len(results)}")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
