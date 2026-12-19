"""全局配置。

所有配置通过环境变量注入，便于在华为云 ECS 上以环境变量方式部署，
无需修改代码。未配置大模型时，系统自动降级为「规则编排模式」。
"""
import os
from functools import lru_cache

from dotenv import load_dotenv

load_dotenv()


def _env(key: str, default: str = "") -> str:
    return os.getenv(key, default).strip()


class Settings:
    """运行期配置。"""

    # 大模型（OpenAI 兼容）
    llm_base_url: str = _env("LLM_BASE_URL")
    llm_api_key: str = _env("LLM_API_KEY")
    llm_model: str = _env("LLM_MODEL", "deepseek-v4")
    llm_timeout: float = float(_env("LLM_TIMEOUT", "60"))
    # 多模态视觉模型（识别缺陷照片 / 仪表读数）；不配置则沿用 LLM_MODEL，
    # 若该模型不支持图像，调用失败会自动降级为演示模式
    llm_vision_model: str = _env("LLM_VISION_MODEL") or _env("LLM_MODEL", "deepseek-v4")

    # Java 业务后端
    java_api_base: str = _env("JAVA_API_BASE", "http://localhost:8080/api").rstrip("/")
    # Agent 服务访问业务后端的服务令牌（与后端 SERVICE_TOKEN 保持一致）
    service_token: str = _env("SERVICE_TOKEN", "pi-service-demo-token")
    # 标准 MCP 与 REST 工具层认证；生产必须覆盖默认值。
    # 只读令牌只能查询/检索，写令牌才可上报缺陷、创建工单。
    # 未单独配置时回退旧 MCP_AUTH_TOKEN，保持旧客户端兼容。
    mcp_auth_token: str = _env("MCP_AUTH_TOKEN") or _env("SERVICE_TOKEN", "pi-service-demo-token")
    mcp_read_token: str = _env("MCP_READ_TOKEN") or mcp_auth_token
    mcp_write_token: str = _env("MCP_WRITE_TOKEN") or mcp_auth_token
    cors_origins: str = _env("CORS_ORIGINS", "http://localhost:5173,http://127.0.0.1:5173")

    # Embedding（可选：配置后知识库启用「BM25 + 向量」混合检索；不配置为纯 BM25）
    embed_base_url: str = _env("EMBED_BASE_URL")
    embed_api_key: str = _env("EMBED_API_KEY")
    embed_model: str = _env("EMBED_MODEL", "embedding-3")

    # 视觉工具允许访问的远程图片域名（逗号分隔）。默认仅保留 RFC 2606 演示域名；
    # 生产必须显式配置实际 OBS 域名，防止模型通过图片 URL 探测内网/云元数据。
    vision_url_allowlist: str = _env("VISION_URL_ALLOWLIST", "obs.example.com")

    # Agent 自主规划的最大工具调用步数（防止死循环）
    agent_max_steps: int = int(_env("AGENT_MAX_STEPS", "10"))
    # 自主任务与待审批记录持久化（不含用户令牌）
    agent_task_db: str = _env("AGENT_TASK_DB", "data/agent_tasks.db")

    # 定时自主巡检（无人值守）：开启后 Agent 按周期自主执行全站巡检并归档任务
    patrol_enabled: bool = _env("AUTONOMOUS_PATROL_ENABLED", "false").lower() == "true"
    patrol_interval_hours: float = float(_env("AUTONOMOUS_PATROL_INTERVAL_H", "12"))
    patrol_initial_delay_min: float = float(_env("AUTONOMOUS_PATROL_DELAY_MIN", "2"))

    # 华为云 OCR
    ocr_enabled: bool = _env("HUAWEI_OCR_ENABLED", "false").lower() == "true"
    ocr_endpoint: str = _env("HUAWEI_OCR_ENDPOINT")
    ocr_ak: str = _env("HUAWEI_OCR_AK")
    ocr_sk: str = _env("HUAWEI_OCR_SK")
    ocr_project_id: str = _env("HUAWEI_OCR_PROJECT_ID")

    # 缺陷检测
    defect_enabled: bool = _env("DEFECT_MODEL_ENABLED", "false").lower() == "true"
    defect_url: str = _env("DEFECT_MODEL_URL")
    # 演示图集/健康度线索是否允许自动写缺陷；生产必须 false
    demo_auto_defects: bool = _env("DEMO_AUTO_DEFECTS", "false").lower() == "true"

    @property
    def llm_enabled(self) -> bool:
        return bool(self.llm_base_url and self.llm_api_key)

    @property
    def embed_enabled(self) -> bool:
        return bool(self.embed_base_url and self.embed_api_key and self.embed_model)


@lru_cache
def get_settings() -> Settings:
    return Settings()
