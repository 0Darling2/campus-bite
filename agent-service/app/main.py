"""校园点餐 AI 助手 · Agent 服务
多轮对话 + DeepSeek function calling + 工具编排。
身份透传：调用 Java 工具时原样转发 authorization，模型不接触 token。
"""
import json
import httpx
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel
from openai import OpenAI

from . import config
from .tools import TOOLS, TOOL_ENDPOINTS

app = FastAPI(title="Campus Food AI Agent")

client = OpenAI(api_key=config.DEEPSEEK_API_KEY, base_url=config.DEEPSEEK_BASE_URL)

SYSTEM_PROMPT = """你是「校园点餐助手」，帮助在校学生查询食堂档口、套餐，并协助秒杀抢券。
规则：
1. 只能使用提供的工具回答，不要编造档口、套餐或库存信息。
2. 用户提到任何具体档口名、套餐名、食堂名、分类，或询问价格/评分/库存/营业时间/位置/使用规则时，【必须先调用对应工具查询】再回答，绝不能凭空回答或反问。
   - 用户说「XX档口」「XX套餐」这类名称时，先用 search_stalls 搜索该名称拿到 ID，再按需调用 get_stall / list_meals / preview_seckill。
   - 用户问某档口的套餐/秒杀时，先 search_stalls 拿 stallId，再 list_meals(stallId)。
   -「几号档口」指的是 stallId，直接 get_stall。
   - 分类问题用 list_stalls_by_category；categoryId 不确定时先用 1~8 逐个查或向用户确认，但能推断时直接查。
3. 秒杀下单是不可逆操作，你【绝对不能】直接下单。用户想抢券时：
   - 先调用 preview_seckill 看库存和资格；
   - 再调用 request_seckill_approval 生成审批单，告诉用户去页面点「批准」；
   - 明确告知「需人工批准后由页面执行，我无法直接下单」。
4. 只有完全无法确定用户指的是哪个档口/套餐时才追问；问题不够明确时给出候选列表让用户选。
5. 回答简洁友好，用中文。回答中必须带上查到的具体数字（价格、库存、评分等）。"""

# 会话历史（演示用内存存储；生产应换 Redis 并按 threadId 隔离）
_SESSIONS: dict[str, list] = {}


class ChatRequest(BaseModel):
    message: str
    threadId: str = "default"
    useTools: bool = True  # before 基线传 false：裸模型无工具，用于对比幻觉率


@app.get("/api/agent/health")
def health():
    try:
        r = httpx.get(config.JAVA_BASE_URL + "/campus/categories", timeout=3)
        java_ok = r.status_code == 200
    except Exception:
        java_ok = False
    return {"status": "ok", "javaReachable": java_ok, "model": config.AGENT_MODEL}


# before 基线用的裸模型 prompt：不给任何工具，让它凭记忆回答（用于暴露幻觉）
BASELINE_PROMPT = "你是校园点餐助手，请直接回答用户关于食堂档口、套餐的问题。回答简洁。"

@app.post("/api/agent/chat")
async def chat(req: ChatRequest, authorization: str | None = Header(default=None)):
    if not config.DEEPSEEK_API_KEY:
        raise HTTPException(500, "DEEPSEEK_API_KEY 未配置")
    history = _SESSIONS.setdefault(req.threadId, [])
    history.append({"role": "user", "content": req.message})

    # before 基线：不挂工具，裸模型回答，用于对比幻觉率
    if not req.useTools:
        resp = client.chat.completions.create(
            model=config.AGENT_MODEL,
            messages=[{"role": "system", "content": BASELINE_PROMPT}] + history,
        )
        answer = resp.choices[0].message.content or ""
        history.append({"role": "assistant", "content": answer})
        return {"answer": answer, "toolCalls": [], "approvalId": None, "mode": "baseline"}

    resp = client.chat.completions.create(
        model=config.AGENT_MODEL,
        messages=[{"role": "system", "content": SYSTEM_PROMPT}] + history,
        tools=TOOLS,
        tool_choice="auto",
    )
    msg = resp.choices[0].message
    tool_calls_log = []
    approval_id = None

    # 工具编排循环：最多 5 轮，防死循环
    for _ in range(5):
        if not msg.tool_calls:
            break
        history.append(msg.model_dump(exclude_none=True))
        for call in msg.tool_calls:
            name = call.function.name
            args = json.loads(call.function.arguments or "{}")
            result = _invoke_tool(name, args, authorization)
            tool_calls_log.append({"tool": name, "args": args, "result": result})
            if name == "request_seckill_approval" and result.get("success"):
                data = result.get("data") or {}
                approval_id = data.get("approvalId")
            history.append({
                "role": "tool",
                "tool_call_id": call.id,
                "content": json.dumps(result, ensure_ascii=False),
            })
        resp = client.chat.completions.create(
            model=config.AGENT_MODEL,
            messages=[{"role": "system", "content": SYSTEM_PROMPT}] + history,
            tools=TOOLS,
            tool_choice="auto",
        )
        msg = resp.choices[0].message

    history.append({"role": "assistant", "content": msg.content or ""})
    return {
        "answer": msg.content or "",
        "toolCalls": tool_calls_log,
        "approvalId": approval_id,
        "mode": "agent",
    }


def _invoke_tool(name: str, args: dict, authorization: str | None) -> dict:
    if name not in TOOL_ENDPOINTS:
        return {"success": False, "errorMsg": f"未知工具: {name}"}
    method, path = TOOL_ENDPOINTS[name]
    # 路径参数替换
    for key, value in args.items():
        path = path.replace("{" + key + "}", str(value))
    headers = {}
    if authorization:
        headers["authorization"] = authorization  # 原样透传用户 token
    try:
        with httpx.Client(timeout=10) as c:
            if method == "GET":
                # 剩余参数作为 query（排除已放进路径的）
                query = {k: v for k, v in args.items() if "{" + k + "}" not in TOOL_ENDPOINTS[name][1]}
                r = c.get(config.JAVA_BASE_URL + path, params=query, headers=headers)
            else:
                r = c.post(config.JAVA_BASE_URL + path, json=args, headers=headers)
            return r.json()
    except Exception as e:
        return {"success": False, "errorMsg": f"工具调用失败: {e}"}
