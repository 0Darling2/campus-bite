"""配置：环境变量优先，.env 兜底。密钥绝不写死在代码里。"""
import os
from dotenv import load_dotenv

load_dotenv()

DEEPSEEK_API_KEY = os.getenv("DEEPSEEK_API_KEY", "")
DEEPSEEK_BASE_URL = os.getenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com/v1")
AGENT_MODEL = os.getenv("AGENT_MODEL", "deepseek-chat")
JAVA_BASE_URL = os.getenv("JAVA_BASE_URL", "http://127.0.0.1:8081").rstrip("/")
AGENT_APPROVAL_KEY = os.getenv("AGENT_APPROVAL_KEY", "campus-dev-approval-key-change-me")
