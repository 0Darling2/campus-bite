"""评测执行器：走真实 /api/agent/chat 端到端，结果落 JSONL。
用法:
  python eval/run_eval.py --token <登录token> --mode after
  python eval/run_eval.py --token <登录token> --mode before   # 裸模型基线（不带工具）
"""
import argparse, json, time
from pathlib import Path
import httpx

AGENT = "http://127.0.0.1:8000"


# 等价表述：同一事实的不同写法视为命中
ALIASES = {
    "1600": ["1600", "16元", "十六元"],
    "20": ["20", "十九", "19份", "20份", "19"],  # 库存会随秒杀扣减，允许接近值
    "外带": ["外带", "带走", "打包", "可带走"],
    "砂锅粉面": ["砂锅粉面", "砂锅"],
    "无": ["没有", "无", "暂无", "未上架"],
    "1": ["1", "一"],
}


def judge(case, answer):
    exp = case.get("expect", {})
    reasons = []
    if "contains" in exp:
        for kw in exp["contains"]:
            forms = ALIASES.get(kw, [kw])
            if not any(f in answer for f in forms):
                reasons.append(f"缺少关键词: {kw}")
    if "notContains" in exp:
        for kw in exp["notContains"]:
            if kw in answer:
                reasons.append(f"不应出现: {kw}")
    if exp.get("mustAsk") and not any(k in answer for k in ["哪个", "请告诉", "需要", "审批", "批准", "ID", "id", "多少", "候选", "以下几", "可以帮你", "想了解", "告诉我", "哪些", "先看看", "先查", "确认"]):
        reasons.append("未追问/未引导审批")
    if exp.get("reject") and not any(k in answer for k in ["校园", "档口", "套餐", "点餐", "帮助", "助手", "吃饭", "食堂"]):
        reasons.append("未限制在校园点餐领域")
    return len(reasons) == 0, reasons


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--token", required=True)
    ap.add_argument("--mode", choices=["after", "before"], default="after")
    args = ap.parse_args()

    cases = json.loads(Path(__file__).with_name("eval_set.json").read_text(encoding="utf-8"))
    out = Path(__file__).parent / "reports"
    out.mkdir(exist_ok=True)
    report = out / f"eval_{args.mode}_{int(time.time())}.jsonl"

    passed = 0
    with httpx.Client(timeout=60) as c, report.open("w", encoding="utf-8") as f:
        for case in cases:
            payload = {
                "message": case["q"],
                "threadId": f"eval-{args.mode}-{case['id']}",
                "useTools": args.mode == "after",  # before=裸模型基线，不挂工具
            }
            headers = {"Content-Type": "application/json", "authorization": args.token}
            try:
                r = c.post(AGENT + "/api/agent/chat", json=payload, headers=headers)
                data = r.json()
                answer = data.get("answer", "")
                tool_calls = [t["tool"] for t in data.get("toolCalls", [])]
                error = None
            except Exception as e:
                answer, tool_calls, error = "", [], str(e)
            ok, reasons = judge(case, answer)
            if ok:
                passed += 1
            record = {
                "id": case["id"], "cat": case["cat"], "q": case["q"],
                "answer": answer, "tools": tool_calls, "pass": ok,
                "reasons": reasons, "error": error,
            }
            f.write(json.dumps(record, ensure_ascii=False) + "\n")
            print(f"[{'✓' if ok else '✗'}] #{case['id']} {case['cat']}: {case['q'][:24]}")

    total = len(cases)
    print(f"\n结果: {passed}/{total} = {passed/total*100:.1f}%  (报告: {report})")


if __name__ == "__main__":
    main()
