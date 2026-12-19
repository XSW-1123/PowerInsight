"""请求 / 响应数据模型（Pydantic）。"""
from typing import Any, Dict, List, Optional

from pydantic import BaseModel, Field, field_validator


class LLMConfig(BaseModel):
    """浏览器 BYOK 模型配置；密钥只在本请求内存中使用。"""

    baseUrl: str = Field(..., min_length=8, max_length=500)
    apiKey: str = Field(default="", max_length=1000)
    model: str = Field(..., min_length=1, max_length=120)
    visionModel: Optional[str] = Field(default=None, max_length=120)
    provider: Optional[str] = Field(default=None, max_length=32, description="浏览器表单供应商标识，仅用于展示与记忆")

    @field_validator("baseUrl")
    @classmethod
    def validate_base_url(cls, value: str) -> str:
        from urllib.parse import urlparse

        url = value.strip().rstrip("/")
        if url.endswith("/chat/completions"):
            url = url[:-len("/chat/completions")].rstrip("/")
        parsed = urlparse(url)
        host = (parsed.hostname or "").lower()
        if parsed.scheme not in ("http", "https") or not host:
            raise ValueError("模型地址必须是合法的 http(s) URL")
        if parsed.username or parsed.password or parsed.query or parsed.fragment:
            raise ValueError("模型地址不能包含凭据、查询参数或片段")
        if host in ("169.254.169.254", "metadata.google.internal"):
            raise ValueError("禁止使用云元数据地址作为模型服务")
        return url

    @field_validator("apiKey", "model", "visionModel")
    @classmethod
    def trim_text(cls, value: Optional[str]) -> Optional[str]:
        return value.strip() if isinstance(value, str) else value


class LLMProbeRequest(BaseModel):
    config: LLMConfig


class ApprovalDecisionRequest(BaseModel):
    """审批续跑仍需同一浏览器模型配置；密钥只在本请求使用。"""

    llmConfig: Optional[LLMConfig] = None


class ChatRequest(BaseModel):
    """智能体对话请求，与 Java 后端 AgentChatRequest 保持一致。"""

    sessionId: Optional[str] = Field(default=None, description="会话 ID，为空则服务端生成")
    message: str = Field(..., min_length=1, max_length=2000, description="用户自然语言指令")
    deviceId: Optional[int] = Field(default=None, description="可选：指定设备 ID")
    imageUrl: Optional[str] = Field(default=None, description="可选：本次指令关联的巡检照片地址")
    history: Optional[List[Dict[str, str]]] = Field(
        default=None, description="最近若干轮对话（role/content），用于多轮上下文补全"
    )
    llmConfig: Optional["LLMConfig"] = Field(
        default=None, description="浏览器本地 BYOK 配置；仅用于本请求，不落服务端数据库"
    )

    @field_validator("message")
    @classmethod
    def message_not_blank(cls, v: str) -> str:
        if not v.strip():
            raise ValueError("message 不能为空白")
        return v

    @field_validator("history")
    @classmethod
    def bound_history(cls, value: Optional[List[Dict[str, str]]]) -> Optional[List[Dict[str, str]]]:
        """限制客户端上下文长度，避免历史消息无界占用模型上下文。"""
        if not value:
            return []
        cleaned: List[Dict[str, str]] = []
        for item in value[-12:]:
            role = str(item.get("role", ""))
            content = str(item.get("content", ""))[:1200]
            if role in ("user", "assistant") and content.strip():
                cleaned.append({"role": role, "content": content})
        return cleaned


class ToolTrace(BaseModel):
    """ReAct 单步轨迹，用于前端展示与「可解释性」加分。"""

    step: int
    agent: str
    thought: str
    action: Optional[str] = None
    action_input: Optional[Dict[str, Any]] = None
    observation: Optional[Any] = None
    durationMs: Optional[int] = Field(default=None, description="该步工具执行耗时（毫秒），运行审计用")


class ChatResponse(BaseModel):
    """智能体对话响应，与 Java 后端 AgentChatResponse 保持一致。"""

    sessionId: str
    answer: str
    agentsInvolved: List[str] = Field(default_factory=list)
    trace: List[ToolTrace] = Field(default_factory=list)
    defectNo: Optional[str] = None
    workOrderNo: Optional[str] = None
    mode: str = Field(default="workflow", description="llm=真实模型自主工具调用；workflow=离线确定性工作流")
    executionMode: Optional[str] = Field(default=None, description="REACT_TOOL_CALLING / DETERMINISTIC_WORKFLOW")
    authMode: Optional[str] = Field(default=None, description="DELEGATED_USER / SERVICE_AGENT")
    runId: Optional[str] = Field(default=None, description="持久化任务 ID")
    taskStatus: Optional[str] = Field(default=None, description="RUNNING/WAITING_APPROVAL/COMPLETED/FAILED/CANCELLED")
    pendingApproval: Optional[Dict[str, Any]] = Field(default=None, description="待用户审批的高风险工具调用")
    runMs: Optional[int] = Field(default=None, description="本次任务编排总耗时（毫秒），运行审计用")
    imageUrl: Optional[str] = Field(default=None, description="本任务关联的巡检照片地址")


class DetectRequest(BaseModel):
    imageUrl: str = Field(..., min_length=1)
    detectType: str = Field(default="DEFECT", description="DEFECT 或 METER")


class KbQuery(BaseModel):
    query: str = Field(..., min_length=1)
    topK: int = Field(default=3, ge=1, le=10, description="返回片段数，1~10")


class PredictItem(BaseModel):
    """单台设备的健康预测输入：设备档案 + 其历史缺陷记录。"""

    device: Dict[str, Any]
    defects: List[Dict[str, Any]] = Field(default_factory=list)


class PredictRequest(BaseModel):
    """批量设备健康画像请求。"""

    devices: List[PredictItem] = Field(default_factory=list)