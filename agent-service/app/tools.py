"""工具注册表：参数窄、语义明确、可审计。模型只能按意图选工具并填业务参数。"""
TOOLS = [
    {
        "type": "function",
        "function": {
            "name": "get_stall",
            "description": "根据档口ID查询食堂档口的详情（名称、所在食堂、窗口、评分、人均、营业时间）",
            "parameters": {
                "type": "object",
                "properties": {"stallId": {"type": "integer", "description": "档口ID"}},
                "required": ["stallId"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "search_stalls",
            "description": "按档口名称关键词搜索食堂档口",
            "parameters": {
                "type": "object",
                "properties": {"keyword": {"type": "string", "description": "档口名关键词"}},
                "required": ["keyword"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "list_stalls_by_category",
            "description": "按分类查档口；categoryId: 1中餐 2面食 3轻食 4饮品 5小吃 6清真 7教工 8风味",
            "parameters": {
                "type": "object",
                "properties": {"categoryId": {"type": "integer"}},
                "required": ["categoryId"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "list_meals",
            "description": "查询某个档口可供选择的套餐（含秒杀套餐与库存）",
            "parameters": {
                "type": "object",
                "properties": {"stallId": {"type": "integer", "description": "档口ID"}},
                "required": ["stallId"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "get_sign_count",
            "description": "查询当前学生本月校园签到天数（无需参数，身份由登录态决定）",
            "parameters": {"type": "object", "properties": {}},
        },
    },
    {
        "type": "function",
        "function": {
            "name": "preview_seckill",
            "description": "预览某套餐的秒杀资格：库存、是否在时间窗、是否已抢过（只读，不改变状态）",
            "parameters": {
                "type": "object",
                "properties": {"mealId": {"type": "integer", "description": "秒杀套餐ID"}},
                "required": ["mealId"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "request_seckill_approval",
            "description": "申请秒杀审批单。秒杀是不可逆操作，必须先申请并由人工批准，不能直接下单。返回 approvalId。",
            "parameters": {
                "type": "object",
                "properties": {"mealId": {"type": "integer", "description": "秒杀套餐ID"}},
                "required": ["mealId"],
            },
        },
    },
]

# 工具名 → Java 端点（路径 + 方法 + 参数位置）
TOOL_ENDPOINTS = {
    "get_stall":            ("GET",  "/api/agent/tools/stall/{stallId}"),
    "search_stalls":        ("GET",  "/api/agent/tools/stalls"),
    "list_stalls_by_category": ("GET", "/api/agent/tools/stalls/by-category"),
    "list_meals":           ("GET",  "/api/agent/tools/meals"),
    "get_sign_count":       ("GET",  "/api/agent/tools/sign/count"),
    "preview_seckill":      ("GET",  "/api/agent/tools/seckill/preview"),
    "request_seckill_approval": ("POST", "/api/agent/tools/seckill/request-approval"),
}
