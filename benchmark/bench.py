"""校园点餐平台 · 并发压测脚本（asyncio 实现，无需 JMeter）
对比两种场景的吞吐/延迟：
  1) 缓存预热后查档口（走 Redis 逻辑过期缓存）
  2) 秒杀预览接口（Lua 原子预检）
用法（D5 起默认全部经统一网关 :8080，不再直连旧单体 8081）:
  python benchmark/bench.py --concurrency 50 --requests 500 --token <学生token>
  python benchmark/bench.py --base http://127.0.0.1:18080 --concurrency 20 --requests 200
"""
import argparse, asyncio, os, time, statistics
import httpx

# D5：压测入口统一走网关；可用 --base 或环境变量 GATEWAY_BASE 覆盖
BASE = os.environ.get("GATEWAY_BASE", "http://127.0.0.1:8080").rstrip("/")


async def worker(client, url, headers, n, results):
    latencies = []
    errors = 0
    for _ in range(n):
        t0 = time.perf_counter()
        try:
            r = await client.get(url, headers=headers)
            latencies.append((time.perf_counter() - t0) * 1000)
            if r.status_code != 200:
                errors += 1
        except Exception:
            errors += 1
    results.append((latencies, errors))


async def run(url, headers, concurrency, total):
    per = total // concurrency
    results = []
    async with httpx.AsyncClient(timeout=10) as client:
        # 预热连接
        await client.get(BASE + "/campus/categories")
        tasks = [asyncio.create_task(worker(client, url, headers, per, results)) for _ in range(concurrency)]
        t0 = time.perf_counter()
        await asyncio.gather(*tasks)
        elapsed = time.perf_counter() - t0

    all_lat = [x for r, _ in results for x in r]
    errors = sum(e for _, e in results)
    if not all_lat:
        return {"qps": 0, "errors": errors}
    all_lat.sort()
    p50 = statistics.median(all_lat)
    p95 = all_lat[int(len(all_lat) * 0.95)]
    p99 = all_lat[int(len(all_lat) * 0.99)]
    return {
        "qps": round(len(all_lat) / elapsed, 1),
        "avg_ms": round(statistics.mean(all_lat), 1),
        "p50_ms": round(p50, 1),
        "p95_ms": round(p95, 1),
        "p99_ms": round(p99, 1),
        "errors": errors,
        "total": len(all_lat) + errors,
    }


def main():
    global BASE
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default=BASE, help="网关地址（默认 http://127.0.0.1:8080）")
    ap.add_argument("--concurrency", type=int, default=50)
    ap.add_argument("--requests", type=int, default=500)
    ap.add_argument("--token", default="", help="登录token（秒杀预览需要）")
    args = ap.parse_args()
    BASE = args.base.rstrip("/")
    headers = {"authorization": args.token} if args.token else {}

    # 预热档口缓存（逻辑过期方案要求预热）
    import subprocess
    subprocess.run(["curl", "-s", BASE + "/campus/stall/1"], capture_output=True)
    for i in range(1, 17):
        subprocess.run(["curl", "-s", f"{BASE}/campus/stall/{i}"], capture_output=True)

    scenarios = {
        "档口详情(缓存命中)": BASE + "/campus/stall/1",
        "档口列表(DB分页)": BASE + "/campus/stalls?categoryId=1&current=1",
        # 只读秒杀预览经网关路由到 catalog-service（不触发扣减，不需要审批/写工具）
        "秒杀预览(只读元数据)": BASE + "/api/agent/tools/seckill/preview?mealId=3",
    }
    print(f"并发数={args.concurrency}  总请求={args.requests}\n")
    print(f"{'场景':<24}{'QPS':>8}{'平均ms':>9}{'P95ms':>9}{'P99ms':>9}{'错误':>6}")
    print("-" * 66)
    for name, url in scenarios.items():
        r = asyncio.run(run(url, headers, args.concurrency, args.requests))
        print(f"{name:<24}{r['qps']:>8}{r.get('avg_ms',0):>9}{r.get('p95_ms',0):>9}{r.get('p99_ms',0):>9}{r['errors']:>6}")


if __name__ == "__main__":
    main()
