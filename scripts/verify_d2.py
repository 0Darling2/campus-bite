#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Phase D2 验收脚本：user-service(8081) + catalog-service(8082) 拆分后的端到端验证。

覆盖内容：
  1. 经网关完成登录/用户接口（由 user-service 处理）与目录读接口（由 catalog-service 处理）；
  2. 数据隔离 T1–T7、T11 在新微服务上的回归；
  3. 菜品详情缓存 cache:dish:{id}：读回填 / 命中 / 改价失效（Cache Aside + 延迟双删）/ 防穿透空值 / TTL；
  4. 跨服务内部调用：管理员绑定/解绑商家（user-service -> catalog-service /internal/catalog）、
     评价列表补作者昵称（catalog-service -> user-service /internal/user/batch）；
  5. 下游纵深防御：直连 8081/8082 伪造 X-User-* 或缺少/错误 X-Gateway-Token -> 401/403，
     /internal/** 无 X-Internal-Token -> 401、带正确密钥 -> 200，经网关 /internal/** -> 404。

用法：
    GATEWAY_BASE=http://127.0.0.1:18080 python scripts/verify_d2.py \
        --report docs/evidence/d2_verify_report.txt

仅使用 Python 标准库。Redis 只清理脚本自己创建的 cache:dish:{临时菜品id}、
缓存防穿透测试用的固定不存在 id 键、rate:gw:* 限流键，以及脚本自己登录产生的 login:token:*。
绝不 FLUSH。测试用临时菜品会在 finally 中删除。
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
USER_BASE = os.environ.get("USER_BASE", "http://127.0.0.1:8081").rstrip("/")
CATALOG_BASE = os.environ.get("CATALOG_BASE", "http://127.0.0.1:8082").rstrip("/")
REDIS_HOST = os.environ.get("REDIS_HOST", "127.0.0.1")
REDIS_PORT = int(os.environ.get("REDIS_PORT", "6379"))

# 网关与服务间共享密钥的本地开发默认值；可用环境变量覆盖，不要在报告中打印密钥明文
GATEWAY_TOKEN = os.environ.get("CAMPUS_GATEWAY_TOKEN", "campus-dev-gateway-token-change-me")
INTERNAL_TOKEN = os.environ.get("CAMPUS_INTERNAL_TOKEN", "campus-dev-internal-token-change-me")

PHONES = {
    "student": os.environ.get("VERIFY_PHONE_STUDENT", "13800138002"),
    "admin": os.environ.get("VERIFY_PHONE_ADMIN", "13900000000"),
    "merchant_a": os.environ.get("VERIFY_PHONE_MERCHANT_A", "13900000001"),
    "merchant_b": os.environ.get("VERIFY_PHONE_MERCHANT_B", "13900000002"),
}

# 专门用于负缓存测试的“确定不存在”的菜品 id
MISSING_DISH_ID = 199999999

results = []
created_tokens = []
temp_dish_ids = []  # (token, dish_id)
student_bound = False  # 记录是否把 student 账号临时绑定为商家，finally 里必须解绑还原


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
    """发送一次 HTTP 请求，返回 (状态码, 响应头小写字典, 原始文本, 解析后的 JSON 或 None)。"""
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
    """经网关发请求：自动带 token 到 Authorization 头。"""
    h = dict(headers or {})
    if token:
        h["authorization"] = token
    return http_request(GATEWAY_BASE, method, path, h, body)


class RedisClient:
    """极简 RESP 客户端（标准库 socket 实现），只在验收脚本里做键检查/清理用。"""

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
    """只清理网关限流键 rate:gw:*（SCAN 而不是 FLUSH）。"""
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
    """走网关完成 dev 验证码登录，返回 token（记录以便结束时清理）。"""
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
    """统一响应包络：{success, errorMsg, data, total}。"""
    return isinstance(data, dict) and "success" in data and "errorMsg" in data and "data" in data


def records_from_page(data):
    """分页响应兼容两种形态：直接 List 或 MyBatis-Plus Page.records。"""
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
    global GATEWAY_BASE, student_bound, token_admin
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", default="")
    parser.add_argument("--gateway", default=GATEWAY_BASE)
    parser.add_argument("--user", default=USER_BASE)
    parser.add_argument("--catalog", default=CATALOG_BASE)
    args = parser.parse_args()
    GATEWAY_BASE = args.gateway.rstrip("/")
    user_base = args.user.rstrip("/")
    catalog_base = args.catalog.rstrip("/")
    token_admin = None

    lines = []
    lines.append("Phase D2 verification report")
    lines.append("time: " + time.strftime("%Y-%m-%d %H:%M:%S"))
    lines.append(f"gateway: {GATEWAY_BASE}")
    lines.append(f"user:    {user_base}")
    lines.append(f"catalog: {catalog_base}")
    lines.append("")

    try:
        redis = RedisClient(REDIS_HOST, REDIS_PORT)
    except Exception as e:
        print(f"FATAL: cannot connect redis {REDIS_HOST}:{REDIS_PORT}: {e}")
        sys.exit(2)

    try:
        try:
            clear_rate_limit_keys(redis)
        except Exception as e:
            print(f"WARN: clear rate keys failed: {e}")

        # ---------------- 1. 经网关登录（user-service） ----------------
        tokens = {}
        try:
            for role_key in ("student", "admin", "merchant_a", "merchant_b"):
                tokens[role_key] = login(redis, PHONES[role_key])
            record("D2-login", "4 个角色账号经网关验证码登录成功（user-service）", True, "tokens issued")
        except Exception as e:
            record("D2-login", "4 个角色账号经网关验证码登录成功（user-service）", False, str(e))
            raise

        token_student = tokens["student"]
        token_admin = tokens["admin"]
        token_ma = tokens["merchant_a"]

        # ---------------- 2. user-service 经网关接口 ----------------
        s_me, _, _, d_me = gw("GET", "/user/me", token_student)
        me = (d_me or {}).get("data") or {}
        record("D2-user-me", "GET /user/me 经网关由 user-service 返回 id=1010 role=0",
               s_me == 200 and me.get("id") == 1010 and me.get("role") == 0,
               f"status={s_me} id={me.get('id')} role={me.get('role')}")

        # 匿名访问受保护接口仍然 401 Result 包络
        s_anon, _, _, d_anon = gw("GET", "/user/me")
        record("D2-user-anon", "匿名 GET /user/me -> 401 Result 包络",
               s_anon == 401 and is_result_envelope(d_anon), f"status={s_anon}")

        # 管理员查看商家列表（user-service 调用 catalog 内部接口补 stall_name，验证跨服务调用）
        s_m, _, text_m, d_m = gw("GET", "/admin/merchants", token_admin)
        merchants = (d_m or {}).get("data") if isinstance(d_m, dict) else None
        if isinstance(merchants, dict):
            merchants = merchants.get("records")
        merchants = merchants or []
        has_stall_name = any(isinstance(r, dict) and r.get("stall_name") for r in merchants)
        record("D2-admin-merchants", "管理员 GET /admin/merchants 返回商家列表且 stall_name 已补齐（user->catalog 内部调用）",
               s_m == 200 and (d_m or {}).get("success") and len(merchants) >= 2 and has_stall_name,
               f"status={s_m} rows={len(merchants)} has_stall_name={has_stall_name}")

        # 商家 token 调 /admin/merchants -> 403
        s_am, _, _, d_am = gw("GET", "/admin/merchants", token_ma)
        record("D2-admin-merchants-403", "商家 token GET /admin/merchants -> 403",
               s_am == 403 and is_result_envelope(d_am), f"status={s_am}")

        # ---------------- 3. catalog-service 经网关：匿名目录读 ----------------
        s_cat, _, _, d_cat = gw("GET", "/campus/categories")
        record("D2-campus-categories", "GET /campus/categories 经网关匿名可读（catalog-service）",
               s_cat == 200 and (d_cat or {}).get("success"), f"status={s_cat}")

        s_stalls, _, _, d_stalls = gw("GET", "/campus/stalls?current=1&size=5")
        stalls_payload = (d_stalls or {}).get("data")
        stall_rows = records_from_page(d_stalls or {}) or (
            stalls_payload if isinstance(stalls_payload, list) else [])
        record("D2-campus-stalls", "GET /campus/stalls 匿名返回档口分页",
               s_stalls == 200 and (d_stalls or {}).get("success") and len(stall_rows) > 0,
               f"status={s_stalls} count={len(stall_rows)}")

        # 档口 1 的在售菜品（shop1 菜品 id 1–3）
        s_sd, _, text_sd, d_sd = gw("GET", "/campus/stall/1/dishes?current=1&size=20")
        sd_rows = records_from_page(d_sd or {})
        ok_sd = (s_sd == 200 and (d_sd or {}).get("success") and len(sd_rows) >= 3
                 and all(str(r.get("shopId", r.get("shop_id"))) == "1" for r in sd_rows)
                 and all(r.get("status") == 1 for r in sd_rows))
        record("D2-stall-dishes", "GET /campus/stall/1/dishes 返回本档口在售菜品且仅 status=1",
               ok_sd, f"status={s_sd} count={len(sd_rows)}")

        # 菜品详情（shop1 的菜品 id=1）返回 DishDetailVO 语义字段
        s_dd, _, text_dd, d_dd = gw("GET", "/campus/dish/1")
        detail = (d_dd or {}).get("data") or {}
        ok_dd = (s_dd == 200 and (d_dd or {}).get("success")
                 and detail.get("dishId") == 1 and detail.get("stallId") == 1
                 and "name" in detail and "price" in detail and "allergens" in detail)
        record("D2-dish-detail-vo", "GET /campus/dish/1 返回 DishDetailVO（dishId/stallId/数组字段）",
               ok_dd, f"status={s_dd} dishId={detail.get('dishId')} stallId={detail.get('stallId')} keys={sorted(detail.keys())[:6]}")

        # 评价列表作者信息由 catalog 调 user /internal/user/batch 补齐
        s_rv, _, text_rv, d_rv = gw("GET", "/campus/reviews/hot?current=1")
        rv_rows = records_from_page(d_rv or {}) or ((d_rv or {}).get("data") or [])
        rv_rows = rv_rows if isinstance(rv_rows, list) else []
        has_author = any(isinstance(r, dict) and r.get("name") for r in rv_rows)
        record("D2-reviews-author", "GET /campus/reviews/hot 作者昵称已补齐（catalog->user 内部调用）",
               s_rv == 200 and (d_rv or {}).get("success") and len(rv_rows) > 0 and has_author,
               f"status={s_rv} rows={len(rv_rows)} has_author={has_author}")

        # ---------------- 4. 商家菜品管理（catalog-service 租户隔离 T1–T7） ----------------
        status, _, text, admin_resp = gw("GET", "/admin/dishes", token_admin)
        rows = records_from_page(admin_resp or {}) or ((admin_resp or {}).get("data") or [])
        rows = rows if isinstance(rows, list) else []
        shop_ids = {str(r.get("shop_id", r.get("shopId"))) for r in rows}
        t7_ok = (status == 200 and admin_resp and admin_resp.get("success")
                 and len(rows) == 48 and all("shop_id" in r for r in rows))
        record("T7", "管理员 GET /admin/dishes 返回 48 道全量菜品且每行带 shop_id",
               t7_ok, f"status={status} rows={len(rows)} contains_shop1_2={('1' in shop_ids, '2' in shop_ids)}")
        shop2_dish = next((r for r in rows if str(r.get("shop_id", r.get("shopId"))) == "2"), None)

        status, _, text, resp = gw("GET", "/merchant/dishes?size=100", token_ma)
        recs = records_from_page(resp or {})
        ok = (status == 200 and resp and resp.get("success") and len(recs) == 3
              and all(str(d.get("shopId", d.get("shop_id"))) == "1" for d in recs))
        record("T1", "商家 A GET /merchant/dishes 仅返回自己档口 3 道菜 (shopId=1)",
               ok, f"status={status} count={len(recs)}")

        if shop2_dish is None:
            record("T2", "商家 A 查商家 B 菜品 -> 菜品不存在", False, "未找到 shop_id=2 菜品")
            record("T3", "商家 A 改/删商家 B 菜品失败且 DB 未变化", False, "未找到 shop_id=2 菜品")
        else:
            sid = shop2_dish["id"]
            orig_name = shop2_dish.get("name")
            status, _, text, resp = gw("GET", f"/merchant/dishes/{sid}", token_ma)
            ok = (resp is not None and resp.get("success") is False
                  and "不存在" in (resp.get("errorMsg") or ""))
            record("T2", f"商家 A GET /merchant/dishes/{sid}(商家B) -> success=false 菜品不存在",
                   ok, f"status={status} body={text[:140]}")
            s_put, _, _, r_put = gw("PUT", f"/merchant/dishes/{sid}", token_ma,
                                    body={"name": "HACKED-BY-A", "price": 1, "categoryId": 1})
            s_del, _, _, r_del = gw("DELETE", f"/merchant/dishes/{sid}", token_ma)
            s_admin, _, _, r_admin = gw("GET", "/admin/dishes", token_admin)
            after_rows = records_from_page(r_admin or {}) or ((r_admin or {}).get("data") or [])
            after = next((r for r in after_rows if r.get("id") == sid), None)
            unchanged = after is not None and after.get("name") == orig_name
            ok = ((r_put is None or r_put.get("success") is False)
                  and (r_del is None or r_del.get("success") is False) and unchanged)
            record("T3", f"商家 A PUT/DELETE /merchant/dishes/{sid}(商家B) 失败且 DB 未变化",
                   ok, f"put_success={r_put and r_put.get('success')} del_success={r_del and r_del.get('success')} unchanged={unchanged}")

        status, _, _, data = gw("GET", "/merchant/dishes", token_student)
        record("T5", "学生 token 调 /merchant/dishes -> 403",
               status == 403 and is_result_envelope(data), f"status={status}")
        s_a, _, _, _ = gw("GET", "/admin/dishes", token_ma)
        s_b, _, _, _ = gw("POST", "/admin/merchants/bind", token_ma, body={"phone": PHONES["student"], "shopId": 1})
        record("T6", "商家 token 调 /admin/dishes、/admin/merchants/bind -> 403",
               s_a == 403 and s_b == 403, f"dishes={s_a} bind={s_b}")

        # ---------------- 5. 菜品详情缓存 cache:dish:{id}（§8B.5） ----------------
        # 临时菜品名带随机后缀，避免影响真实数据；价格先用 111
        dish_name = "D2缓存临时菜品-" + uuid.uuid4().hex[:8]
        s_create, _, text_create, r_create = gw("POST", "/merchant/dishes", token_ma, body={
            "name": dish_name, "price": 111, "categoryId": 1, "shopId": 2,
            "status": 1, "stock": 5, "description": "verify_d2 cache temp",
            "allergens": "花生,芝麻", "mealPeriod": "lunch,dinner",
        })
        new_id = (r_create or {}).get("data") if s_create == 200 and r_create and r_create.get("success") else None
        if new_id is None:
            record("T4", "商家 A POST /merchant/dishes 带 shopId=2 被强制覆盖为 shop_id=1", False,
                   f"status={s_create} body={text_create[:200]}")
            record("C1-cache", "菜品缓存 miss 回填 / 命中 / 改价失效", False, "临时菜品创建失败，无法继续缓存验证")
            record("C2-negative-cache", "不存在菜品空值缓存防穿透", False, "依赖临时菜品步骤，已跳过")
        else:
            temp_dish_ids.append((token_ma, new_id))
            cache_key = f"cache:dish:{new_id}"
            # 确保起点干净（只删本次临时菜品自己的键）
            try:
                redis.cmd("DEL", cache_key)
            except Exception:
                pass

            s2, _, _, d_detail = gw("GET", f"/merchant/dishes/{new_id}", token_ma)
            detail = (d_detail or {}).get("data") or {}
            shop_val = detail.get("shopId", detail.get("shop_id"))
            record("T4", "商家 A POST /merchant/dishes 带 shopId=2 被强制覆盖为 shop_id=1",
                   s2 == 200 and str(shop_val) == "1" and detail.get("name") == dish_name,
                   f"id={new_id} shopId={shop_val}")

            # 第一次读：缓存未命中 -> 回源 DB -> 回填 Redis
            s_get1, _, text_get1, d_get1 = gw("GET", f"/campus/dish/{new_id}")
            v1 = (d_get1 or {}).get("data") or {}
            cached_raw = redis.cmd("GET", cache_key)
            ttl = redis.cmd("TTL", cache_key)
            c1_ok = (s_get1 == 200 and v1.get("price") == 111 and v1.get("dishId") == new_id
                     and cached_raw is not None and dish_name in cached_raw
                     and ttl is not None and ttl > 0)
            record("C1-cache-fill", "首次 GET /campus/dish/{id} miss 回源并回填 cache:dish:{id}（有 TTL）",
                   c1_ok, f"status={s_get1} price={v1.get('price')} cache_exists={cached_raw is not None} ttl={ttl}")

            # 第二次读：应命中缓存；同时验证 allergens 逗号串转成数组
            s_get2, _, _, d_get2 = gw("GET", f"/campus/dish/{new_id}")
            v2 = (d_get2 or {}).get("data") or {}
            c1b_ok = (s_get2 == 200 and v2.get("price") == 111
                      and isinstance(v2.get("allergens"), list) and "花生" in (v2.get("allergens") or [])
                      and isinstance(v2.get("mealPeriod"), list))
            record("C1-cache-hit", "再次 GET /campus/dish/{id} 命中缓存，allergens/mealPeriod 转为数组",
                   c1b_ok, f"status={s_get2} price={v2.get('price')} allergens={v2.get('allergens')} mealPeriod={v2.get('mealPeriod')}")

            # 商家改价 111 -> 222：服务端删除缓存 + 500ms 后延迟双删
            s_upd, _, text_upd, r_upd = gw("PUT", f"/merchant/dishes/{new_id}", token_ma,
                                           body={"name": dish_name, "price": 222, "categoryId": 1,
                                                 "status": 1, "stock": 5, "description": "verify_d2 cache temp updated"})
            s_get3, _, _, d_get3 = gw("GET", f"/campus/dish/{new_id}")
            v3 = (d_get3 or {}).get("data") or {}
            # 立刻读应为新价 222（缓存已失效回源，或缓存已是新值）
            imm_ok = (s_upd == 200 and (r_upd or {}).get("success") is True
                      and s_get3 == 200 and v3.get("price") == 222)
            # 等待延迟双删执行后再确认缓存内容不残留旧价
            time.sleep(0.9)
            raw_after = redis.cmd("GET", cache_key)
            no_stale = raw_after is None or "222" in raw_after
            s_get4, _, _, d_get4 = gw("GET", f"/campus/dish/{new_id}")
            v4 = (d_get4 or {}).get("data") or {}
            after_ok = s_get4 == 200 and v4.get("price") == 222
            record("C1-cache-evict", "商家 PUT 改价 111->222 后缓存失效：立即读到新价且无旧值残留（延迟双删）",
                   imm_ok and no_stale and after_ok,
                   f"put_status={s_upd} immediate_price={v3.get('price')} cache_after_delay={'absent' if raw_after is None else 'present'} later_price={v4.get('price')}")

            # 下架菜品（status=0）：学生侧应表现为不存在/已下架，且缓存被清理
            s_down, _, _, r_down = gw("PUT", f"/merchant/dishes/{new_id}", token_ma,
                                      body={"name": dish_name, "price": 222, "categoryId": 1,
                                            "status": 0, "stock": 5, "description": "verify_d2 off shelf"})
            time.sleep(0.7)
            s_off, _, text_off, d_off = gw("GET", f"/campus/dish/{new_id}")
            off_ok = (s_down == 200 and (r_down or {}).get("success") is True
                      and (d_off or {}).get("success") is False and "不存在" in ((d_off or {}).get("errorMsg") or ""))
            record("C1-off-shelf", "商家下架菜品后学生 GET /campus/dish/{id} 返回不存在或已下架",
                   off_ok, f"status={s_off} body={text_off[:100]}")

            # 防穿透：不存在的菜品 id -> 写空串缓存，TTL <= 2min
            neg_key = f"cache:dish:{MISSING_DISH_ID}"
            try:
                redis.cmd("DEL", neg_key)
            except Exception:
                pass
            s_neg, _, text_neg, d_neg = gw("GET", f"/campus/dish/{MISSING_DISH_ID}")
            neg_val = redis.cmd("GET", neg_key)
            neg_ttl = redis.cmd("TTL", neg_key)
            neg_ok = (s_neg == 200 and (d_neg or {}).get("success") is False
                      and neg_val == "" and neg_ttl is not None and 0 < neg_ttl <= 125)
            record("C2-negative-cache", "不存在菜品写入空值缓存 cache:dish:{id}=\"\" 且 TTL<=2min（防穿透）",
                   neg_ok, f"status={s_neg} cache_val_empty={neg_val == ''} ttl={neg_ttl}")
            try:
                redis.cmd("DEL", neg_key)
            except Exception:
                pass

        # ---------------- 6. 管理端目录 + Agent 只读工具路由归属 ----------------
        s_ac, _, _, d_ac = gw("GET", "/admin/categories", token_admin)
        record("D2-admin-categories", "管理员 GET /admin/categories 由 catalog-service 返回",
               s_ac == 200 and (d_ac or {}).get("success"), f"status={s_ac}")
        s_ac_s, _, _, _ = gw("GET", "/admin/categories", token_student)
        record("D2-admin-categories-403", "学生 token GET /admin/categories -> 403", s_ac_s == 403, f"status={s_ac_s}")

        s_ag, _, _, d_ag = gw("GET", "/api/agent/tools/stalls?keyword=", token_student)
        record("D2-agent-stalls", "学生 GET /api/agent/tools/stalls 经网关到 catalog-service",
               s_ag == 200 and (d_ag or {}).get("success"), f"status={s_ag}")
        s_agm, _, _, d_agm = gw("GET", "/api/agent/tools/meals?stallId=1", token_student)
        record("D2-agent-meals", "学生 GET /api/agent/tools/meals?stallId=1 经网关到 catalog-service",
               s_agm == 200 and (d_agm or {}).get("success"), f"status={s_agm}")
        s_ags, _, _, d_ags = gw("GET", "/api/agent/tools/sign/count", token_student)
        record("D2-agent-sign", "学生 GET /api/agent/tools/sign/count 经网关到 user-service 返回数字",
               s_ags == 200 and (d_ags or {}).get("success") and isinstance((d_ags or {}).get("data"), int),
               f"status={s_ags} data={(d_ags or {}).get('data')}")
        s_ags_a, _, _, d_ags_a = gw("GET", "/api/agent/tools/sign/count")
        record("D2-agent-sign-anon", "匿名 GET /api/agent/tools/sign/count -> 401",
               s_ags_a == 401 and is_result_envelope(d_ags_a), f"status={s_ags_a}")

        # ---------------- 7. 管理员绑定/解绑商家（跨服务校验档口 + 租户切换） ----------------
        s_bad, _, text_bad, d_bad = gw("POST", "/admin/merchants/bind", token_admin,
                                       body={"phone": PHONES["student"], "shopId": 999999})
        record("D2-bind-nonexistent", "管理员绑定不存在的档口 999999 -> 失败（user-service 调 catalog 内部接口校验）",
               s_bad == 200 and (d_bad or {}).get("success") is False and "档口不存在" in ((d_bad or {}).get("errorMsg") or ""),
               f"status={s_bad} body={text_bad[:120]}")

        s_bind, _, text_bind, d_bind = gw("POST", "/admin/merchants/bind", token_admin,
                                          body={"phone": PHONES["student"], "shopId": 1})
        if s_bind == 200 and (d_bind or {}).get("success"):
            student_bound = True
        # 绑定后同一 student token 再调 /merchant/dishes：网关重新从 Redis 读角色，应可访问 shop1 的 3 道菜
        s_after_bind, _, _, d_after_bind = gw("GET", "/merchant/dishes?size=100", token_student) if student_bound else (0, None, None, None)
        recs_bind = records_from_page(d_after_bind or {})
        # 此时 shop1 还有本次脚本创建的临时菜品（也被强制落到 shop1），所以断言“包含 1/2/3 且全部 shopId=1”
        bind_ids = {r.get("id") for r in recs_bind if isinstance(r, dict)}
        ok_bind = (student_bound and s_after_bind == 200 and (d_after_bind or {}).get("success")
                   and {1, 2, 3}.issubset(bind_ids)
                   and all(str(r.get("shopId", r.get("shop_id"))) == "1" for r in recs_bind))
        record("D2-bind-flow", "管理员绑定 student 到 shop1 后，该 token 可访问 /merchant/dishes 仅见 shop1 菜品（含 1/2/3）",
               ok_bind, f"bind={"ok" if student_bound else text_bind[:100]} dishes_status={s_after_bind} count={len(recs_bind)}")

        # 解绑：恢复 role=0、shop_id null；下一请求网关重新读 Redis 应立即 403
        if student_bound:
            s_unbind, _, text_unbind, d_unbind = gw("POST", "/admin/merchants/1010/unbind", token_admin)
            if s_unbind == 200 and (d_unbind or {}).get("success"):
                student_bound = False
            s_after_unbind, _, _, d_after_unbind = gw("GET", "/merchant/dishes", token_student)
            # 确认 /user/me 回到 role=0 shopId=null
            s_me2, _, _, d_me2 = gw("GET", "/user/me", token_student)
            me2 = (d_me2 or {}).get("data") or {}
            ok_unbind = (s_unbind == 200 and (d_unbind or {}).get("success") is True
                         and s_after_unbind == 403 and (d_after_unbind or {}).get("success") is False
                         and s_me2 == 200 and me2.get("role") == 0 and me2.get("shopId") is None)
            record("D2-unbind-flow", "管理员解绑后 student 下一请求 /merchant/dishes 立即 403，/user/me 恢复 role=0 shopId=null",
                   ok_unbind, f"unbind={s_unbind} after_status={s_after_unbind} role={me2.get('role')} shopId={me2.get('shopId')}")
        else:
            record("D2-unbind-flow", "管理员解绑后 student 下一请求 /merchant/dishes 立即 403", False, "上一步绑定未成功，跳过")

        # ---------------- 8. 旧 token 无 role（T11） ----------------
        legacy_token = "legacy" + uuid.uuid4().hex
        legacy_key = "login:token:" + legacy_token
        redis.cmd("HSET", legacy_key, "id", "1010", "nickName", "旧token学生", "icon", "")
        redis.cmd("EXPIRE", legacy_key, 600)
        created_tokens.append(legacy_token)
        s_me, _, _, d_me = gw("GET", "/user/me", legacy_token)
        s_mer, _, _, _ = gw("GET", "/merchant/dishes", legacy_token)
        s_adm, _, _, _ = gw("GET", "/admin/dishes", legacy_token)
        ok = (s_me == 200 and d_me and d_me.get("success")
              and s_mer == 403 and s_adm == 403)
        record("T11", "旧 token(无 role) 按学生处理：/merchant、/admin -> 403",
               ok, f"me={s_me} merchant={s_mer} admin={s_adm}")

        # ---------------- 9. 下游纵深防御：直连 8081/8082 ----------------
        # 9.1 直连 user-service：带伪造 X-User-* 但没有网关头 -> 401
        s_d1, _, _, d_d1 = http_request(user_base, "GET", "/user/me", {
            "X-User-Id": "1011", "X-User-Role": "2"})
        # 9.2 直连 user-service：带伪造头和错误的网关头 -> 401（常数时间比较失败）
        s_d2, _, _, d_d2 = http_request(user_base, "GET", "/user/me", {
            "X-User-Id": "1011", "X-User-Role": "2", "X-Gateway-Token": "forged-gw-token"})
        # 9.3 直连 catalog-service 匿名 /campus/categories：没有网关头 -> 401（所有下游请求都必须由网关签发）
        s_d3, _, _, d_d3 = http_request(catalog_base, "GET", "/campus/categories")
        record("D2-downstream-gateway-token",
               "直连 8081/8082 非法请求：无/错误 X-Gateway-Token 或伪造 X-User-* -> 401",
               s_d1 == 401 and s_d2 == 401 and s_d3 == 401
               and is_result_envelope(d_d1) and is_result_envelope(d_d2) and is_result_envelope(d_d3),
               f"user_forged_no_token={s_d1} user_wrong_gw_token={s_d2} catalog_no_gw_token={s_d3}")

        # 9.4 直连 catalog-service：模拟网关注入（正确网关头 + 身份头）
        # 学生角色头调 /merchant/dishes -> 下游 RoleAuthInterceptor 403（纵深兜底）
        s_d4, _, _, d_d4 = http_request(catalog_base, "GET", "/merchant/dishes", {
            "X-Gateway-Token": GATEWAY_TOKEN, "X-User-Id": "1010", "X-User-Role": "0"})
        # 商家 A 身份头调 /merchant/dishes -> 200，租户仍按 shopId=1 过滤
        s_d5, _, _, d_d5 = http_request(catalog_base, "GET", "/merchant/dishes?size=100", {
            "X-Gateway-Token": GATEWAY_TOKEN, "X-User-Id": "1012", "X-User-Role": "1", "X-User-Shop-Id": "1"})
        recs_d5 = records_from_page(d_d5 or {})
        d5_ids = {r.get("id") for r in recs_d5 if isinstance(r, dict)}
        # 同样可能包含脚本临时菜品（shop1），断言包含 1/2/3 且全部属于 shop1
        ok_d4d5 = (s_d4 == 403 and is_result_envelope(d_d4)
                   and s_d5 == 200 and (d_d5 or {}).get("success") and {1, 2, 3}.issubset(d5_ids)
                   and all(str(r.get("shopId", r.get("shop_id"))) == "1" for r in recs_d5))
        record("D2-downstream-role-and-tenant",
               "直连 8082 模拟网关头：学生角色调 /merchant/dishes -> 403；商家身份 -> 200 仅见自己档口菜品",
               ok_d4d5, f"student_status={s_d4} merchant_status={s_d5} count={len(recs_d5)}")

        # 9.5 经网关伪造身份头（G4 在新服务上的回归）
        forged = {"X-User-Id": "1011", "X-User-Role": "2", "X-User-Shop-Id": "2",
                  "X-Gateway-Token": "forged", "X-Internal-Token": "forged"}
        s_f1, _, _, d_f1 = gw("GET", "/user/me", token_student, headers=forged)
        real = (d_f1 or {}).get("data") or {}
        s_f2, _, _, _ = gw("GET", "/admin/dishes", token_student, headers=forged)
        s_f3, _, _, _ = gw("GET", "/merchant/dishes", token_student, headers=forged)
        s_f4, _, _, _ = gw("GET", "/admin/merchants", headers=forged)
        record("G4",
               "经网关伪造 X-User-*/X-Gateway-Token/X-Internal-Token：按真实身份处理不提权",
               s_f1 == 200 and real.get("id") == 1010 and real.get("role") == 0
               and s_f2 == 403 and s_f3 == 403 and s_f4 == 401,
               f"me_id={real.get('id')} me_role={real.get('role')} admin_dishes={s_f2} merchant={s_f3} admin_merchants_anon={s_f4}")

        # 9.6 /internal/**：经网关 -> 404；直连无/错内部密钥 -> 401；正确内部密钥 -> 200
        s_i1, _, _, d_i1 = gw("GET", f"/internal/user/batch?ids=1010,1011", token_admin)
        s_i2, _, _, d_i2 = gw("GET", "/internal/catalog/shops/1/exists", token_admin)
        record("D2-internal-via-gateway", "经网关访问 /internal/user/**、/internal/catalog/** -> 404 JSON",
               s_i1 == 404 and s_i2 == 404 and is_result_envelope(d_i1) and is_result_envelope(d_i2),
               f"user={s_i1} catalog={s_i2}")

        s_n1, _, _, d_n1 = http_request(user_base, "GET", "/internal/user/batch?ids=1010")
        s_n2, _, _, d_n2 = http_request(user_base, "GET", "/internal/user/batch?ids=1010",
                                        {"X-Internal-Token": "wrong-internal"})
        s_n3, _, _, d_n3 = http_request(catalog_base, "GET", "/internal/catalog/shops/1/exists")
        # 只有网关头、没有内部密钥也不能调用内部接口（/internal/** 不走 GatewayIdentityInterceptor）
        s_n4, _, _, d_n4 = http_request(user_base, "GET", "/internal/user/batch?ids=1010",
                                        {"X-Gateway-Token": GATEWAY_TOKEN})
        record("D2-internal-unauthorized",
               "直连 /internal/** 无 X-Internal-Token（或错误/仅网关头）-> 401",
               s_n1 == 401 and s_n2 == 401 and s_n3 == 401 and s_n4 == 401,
               f"user_none={s_n1} user_wrong={s_n2} catalog_none={s_n3} user_only_gw={s_n4}")

        s_ok1, _, text_ok1, d_ok1 = http_request(user_base, "GET", "/internal/user/batch?ids=1010,1011", {
            "X-Internal-Token": INTERNAL_TOKEN})
        batch = (d_ok1 or {}).get("data") if isinstance(d_ok1, dict) else None
        batch = batch if isinstance(batch, list) else []
        got_ids = {u.get("id") for u in batch if isinstance(u, dict)}
        ids_ok = got_ids == {1010, 1011}
        no_sensitive = all("phone" not in u and "password" not in u for u in batch if isinstance(u, dict))
        s_ok2, _, text_ok2, d_ok2 = http_request(catalog_base, "GET", "/internal/catalog/shops/1/exists", {
            "X-Internal-Token": INTERNAL_TOKEN})
        s_ok3, _, text_ok3, d_ok3 = http_request(catalog_base, "GET", "/internal/catalog/shops/999999/exists", {
            "X-Internal-Token": INTERNAL_TOKEN})
        ok_internal = (s_ok1 == 200 and (d_ok1 or {}).get("success") and ids_ok and no_sensitive
                       and s_ok2 == 200 and (d_ok2 or {}).get("data") is True
                       and s_ok3 == 200 and (d_ok3 or {}).get("data") is False)
        record("D2-internal-authorized",
               "带正确 X-Internal-Token 直连内部接口：批量用户脱敏返回、档口存在性 true/false 正确",
               ok_internal,
               f"batch_status={s_ok1} batch_ids={sorted(got_ids)} "
               f"no_phone_password={no_sensitive} exists_1={(d_ok2 or {}).get('data')} exists_999999={(d_ok3 or {}).get('data')}")

        # ---------------- 10. 说明性 SKIP ----------------
        skip("T10", "TenantContext=NONE 访问租户表抛 TenantContextMissingException",
             "由 JUnit 单测 MybatisConfigTest.tenantTableFailsClosedWhenContextNone 覆盖")
        skip("T9", "商家 GET /merchant/orders 仅见自己档口订单", "订单域拆分在 D3/P2，D2 无订单服务")
        skip("NACOS", "Nacos 注册发现 + lb:// 路由",
             "Nacos starter 已接入但默认 NACOS_ENABLED=false（静态 URI 路由）；需要本机 Nacos 时手工开启验证")

    except Exception as e:
        record("FATAL", "验收脚本异常中止", False, repr(e))
    finally:
        # 1) 若 student 仍处于绑定状态（中途失败），用管理员账号解绑还原
        try:
            if student_bound and token_admin:
                gw("POST", "/admin/merchants/1010/unbind", token_admin)
        except Exception as e:
            print(f"WARN: restore student bind failed: {e}", file=sys.stderr)
        # 2) 清理临时菜品（DELETE 会连带删缓存 + 延迟双删）
        for tok, dish_id in temp_dish_ids:
            try:
                gw("DELETE", f"/merchant/dishes/{dish_id}", tok)
            except Exception as e:
                print(f"WARN: cleanup dish {dish_id} failed: {e}", file=sys.stderr)
            try:
                redis.cmd("DEL", f"cache:dish:{dish_id}")
            except Exception:
                pass
        # 3) 清理脚本创建的 login:token:*、防穿透测试键、限流键
        for tok in created_tokens:
            try:
                redis.cmd("DEL", "login:token:" + tok)
            except Exception:
                pass
        try:
            redis.cmd("DEL", f"cache:dish:{MISSING_DISH_ID}")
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
