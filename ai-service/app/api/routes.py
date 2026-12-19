"""HTTP 路由：智能体对话（含 SSE 流式）、图像识别、知识库检索、MCP 工具层。"""
import json
import threading
from typing import Any, Dict, List

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from app.agent.actor import Actor, actor_scope
from app.agent.orchestrator import _AgentSession, orchestrator
from app.agent.react_agent import ReactLoop
from app.agent.task_store import get_task_store
from app.api.auth import require_actor
from app.config import get_settings
from app.llm.client import RuntimeLLMConfig, llm_scope, probe_llm_connection
from app.rag.retriever import knowledge_base
from app.schemas import (ApprovalDecisionRequest, ChatRequest, ChatResponse, DetectRequest,
                         KbQuery, LLMConfig, LLMProbeRequest, PredictRequest)
from app.services.java_client import java_client
from app.tools.predictive import forecast_one, forecast_portraits
from app.tools.thermal import analyze_thermal
from app.tools.vision import detect_defect, read_meter

router = APIRouter(prefix="/v1")

_FINAL = object()  # 流式结束哨兵


@router.get("/health")
def health() -> dict:
    settings = get_settings()
    return {
        "status": "UP",
        "llmEnabled": settings.llm_enabled,
        "knowledgeChunks": len(knowledge_base.docs),
        "ocrEnabled": settings.ocr_enabled,
        "defectModelEnabled": settings.defect_enabled,
    }


@router.post("/agent/chat", response_model=ChatResponse)
def chat(req: ChatRequest, actor: Actor = Depends(require_actor)) -> ChatResponse:
    """智能体对话入口：所有工具继承已通过 Java 校验的用户身份与权限。"""
    with actor_scope(actor), llm_scope(_runtime_llm(req.llmConfig)):
        return orchestrator.run(req)


def _runtime_llm(config: LLMConfig | None) -> RuntimeLLMConfig | None:
    if config is None:
        return None
    return RuntimeLLMConfig(base_url=config.baseUrl, api_key=config.apiKey,
                            model=config.model, vision_model=config.visionModel or "")


@router.post("/agent/llm/test")
def probe_llm(req: LLMProbeRequest, actor: Actor = Depends(require_actor)) -> dict:
    """真实发起一次最小对话，核验 BYOK 地址、密钥与模型是否可用。"""
    return probe_llm_connection(_runtime_llm(req.config))  # type: ignore[arg-type]


@router.get("/agent/llm/status")
def llm_status(actor: Actor = Depends(require_actor)) -> dict:
    """只暴露服务默认模型是否存在及主机，不返回任何密钥。"""
    from urllib.parse import urlparse

    settings = get_settings()
    return {
        "defaultConfigured": settings.llm_enabled,
        "defaultModel": settings.llm_model if settings.llm_enabled else None,
        "defaultEndpointHost": urlparse(settings.llm_base_url).hostname if settings.llm_base_url else None,
        "browserConfigEnabled": True,
    }


@router.post("/agent/chat/stream")
async def chat_stream(req: ChatRequest, request: Request,
                      actor: Actor = Depends(require_actor)) -> StreamingResponse:
    """SSE 流式对话：轨迹事件 + token 级答复流式 + 最终结果。

    事件格式：
    - `data: {"type":"trace","data":{...ToolTrace}}` 每完成一步即推送；
    - `data: {"type":"delta","data":{"text":"..."}}` 大模型模式的答案 token 增量；
    - 最后一条 `type=final`（含 trace/runMs 等审计字段）。
    规则模式无 delta 事件，前端以打字机动画兜底；步骤间演示节奏（STEP_PACE）
    仅在规则模式生效——大模型模式的工具调用本身即有自然延迟。
    编排在独立线程执行，通过 call_soon_threadsafe 把事件安全投递到事件循环；
    客户端断开即停止推送（编排线程自行跑完落库，不浪费带宽）。
    """
    import asyncio

    RULE_STEP_PACE = 0.25
    paced = not get_settings().llm_enabled

    def sse(payload: dict) -> str:
        return f"data: {json.dumps(payload, ensure_ascii=False)}\n\n"

    async def generate():
        loop = asyncio.get_running_loop()
        q: asyncio.Queue = asyncio.Queue()

        def on_event(item) -> None:
            loop.call_soon_threadsafe(q.put_nowait, {"type": "trace", "data": item.model_dump()})

        def on_delta(piece: str) -> None:
            loop.call_soon_threadsafe(q.put_nowait, {"type": "delta", "data": {"text": piece}})

        def worker() -> None:
            try:
                with actor_scope(actor), llm_scope(_runtime_llm(req.llmConfig)):
                    result = orchestrator.run(req, on_event=on_event, on_delta=on_delta)
                loop.call_soon_threadsafe(q.put_nowait, {"type": "final", "data": result.model_dump()})
            except Exception as exc:  # noqa: BLE001
                loop.call_soon_threadsafe(q.put_nowait, {"type": "error", "data": {"message": str(exc)}})
            finally:
                loop.call_soon_threadsafe(q.put_nowait, _FINAL)

        threading.Thread(target=worker, daemon=True).start()
        first = True
        while True:
            item = await q.get()
            if item is _FINAL:
                break
            if paced and not first and item.get("type") == "trace":
                await asyncio.sleep(RULE_STEP_PACE)
            first = False
            if await request.is_disconnected():
                break
            yield sse(item)

    return StreamingResponse(generate(), media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})


# ---------------- 持久任务与人工审批 ----------------

def _owned_run(run_id: str, actor: Actor) -> Dict[str, Any]:
    run = get_task_store().get_run(run_id)
    if not run:
        raise HTTPException(status_code=404, detail="Agent 任务不存在")
    if not actor.delegated or run.get("actor_username") != actor.username:
        if actor.delegated:
            raise HTTPException(status_code=403, detail="不能访问其他用户的 Agent 任务")
    return run


@router.get("/agent/tasks/{run_id}")
def agent_task(run_id: str, actor: Actor = Depends(require_actor)) -> dict:
    """重启后仍可查询真实任务状态、轨迹和待审批项。"""
    run = _owned_run(run_id, actor)
    run.pop("conversation_json", None)  # 模型上下文仅供续跑，不通过查询接口外泄
    store = get_task_store()
    steps = store.list_steps(run_id)
    for step in steps:
        for key in ("action_input_json", "observation_json"):
            if step.get(key):
                try:
                    step[key[:-5]] = json.loads(step[key])
                except json.JSONDecodeError:
                    pass
    approvals = []
    for step in steps:
        obs = step.get("observation")
        if isinstance(obs, dict) and obs.get("approvalId"):
            approval = store.get_approval(str(obs["approvalId"]))
            if approval:
                approvals.append(approval)
    return {"run": run, "steps": steps, "approvals": approvals}


@router.post("/agent/approvals/{approval_id}/approve")
def approve_agent_action(approval_id: str, payload: ApprovalDecisionRequest | None = None,
                          actor: Actor = Depends(require_actor)) -> dict:
    """原子消费审批，按创建审批时冻结的参数执行，避免二次注入与重复派工。"""
    store = get_task_store()
    approval = store.get_approval(approval_id)
    if not approval:
        raise HTTPException(status_code=404, detail="审批不存在")
    _owned_run(str(approval["run_id"]), actor)
    try:
        consumed = store.consume_approval(approval_id, actor, approved=True)
        session = _AgentSession()
        session.session_id = str(store.get_run(str(approval["run_id"]))["session_id"])
        session.task_status = "RUNNING"
        with actor_scope(actor), llm_scope(_runtime_llm(payload.llmConfig if payload else None)):
            loop = ReactLoop(session)
            result = loop.execute_approved(consumed)
        return {"approval": consumed, "result": result, "taskStatus": session.task_status,
                "answer": loop.final_answer, "pendingApproval": session.pending_approval,
                "trace": [t.model_dump() for t in session.trace]}
    except PermissionError as exc:
        raise HTTPException(status_code=403, detail=str(exc)) from exc
    except LookupError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc


@router.post("/agent/approvals/{approval_id}/reject")
def reject_agent_action(approval_id: str, actor: Actor = Depends(require_actor)) -> dict:
    approval = get_task_store().get_approval(approval_id)
    if not approval:
        raise HTTPException(status_code=404, detail="审批不存在")
    _owned_run(str(approval["run_id"]), actor)
    try:
        consumed = get_task_store().consume_approval(approval_id, actor, approved=False)
        return {"approval": consumed, "taskStatus": "CANCELLED", "notExecuted": True}
    except PermissionError as exc:
        raise HTTPException(status_code=403, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc


@router.post("/detect")
def detect(req: DetectRequest) -> dict:
    """图像识别：detectType=DEFECT 缺陷识别；METER 仪表读数；THERMAL 红外热点分析。"""
    if req.detectType.upper() == "METER":
        return read_meter(req.imageUrl)
    if req.detectType.upper() == "THERMAL":
        return analyze_thermal(req.imageUrl)
    return detect_defect(req.imageUrl)


@router.post("/kb/search")
def kb_search(req: KbQuery) -> dict:
    """电力规程知识库检索（RAG）。"""
    hits = knowledge_base.search(req.query, top_k=req.topK)
    return {
        "query": req.query,
        "results": hits,
        "answerable": bool(hits),
        "message": "已返回带来源的知识片段，回答前请核对版本与适用范围" if hits else "未检索到可靠依据，系统不会编造规程答案",
    }


@router.get("/kb/stats")
def kb_stats() -> dict:
    return knowledge_base.stats()


@router.post("/predict/health")
def predict_health(req: PredictRequest) -> dict:
    """设备健康画像与预测性维护。

    批量输出每台设备的劣化趋势、风险分级、剩余安全运行窗口与维护建议，
    对应「从定期检修到预测性维护」的价值跨越；模型确定性、可解释。
    """
    return forecast_portraits([it.model_dump() for it in req.devices])


@router.get("/agent/patrol/status")
def patrol_status() -> dict:
    """定时自主巡检（无人值守）运行状态。"""
    from app.agent import scheduler
    return scheduler.state()


# ---------------- MCP 工具层 ----------------
# 按 Model Context Protocol 的工具描述规范暴露 Agent 的后端能力，
# 可被码道代码智能体等任意 MCP 客户端发现与复用。

MCP_TOOLS: List[Dict[str, Any]] = [
    {
        "name": "query_devices",
        "description": "查询配电房设备台账（名称/编号/健康度/状态），供智能体了解设备资产",
        "inputSchema": {"type": "object", "properties": {
            "keyword": {"type": "string", "description": "按名称或编号过滤，可空"},
        }},
    },
    {
        "name": "report_defect",
        "description": "上报一条缺陷记录（AI 或人工来源），返回缺陷编号",
        "inputSchema": {"type": "object", "properties": {
            "deviceId": {"type": "integer", "description": "关联设备 ID，可空"},
            "defectType": {"type": "string", "enum": ["READING_ANOMALY", "RUST", "OIL_LEAK", "SWITCH_MISPLACE"]},
            "defectLevel": {"type": "string", "enum": ["GENERAL", "SERIOUS", "CRITICAL"]},
            "description": {"type": "string"},
            "suggestion": {"type": "string"},
        }, "required": ["defectType", "defectLevel", "description"]},
    },
    {
        "name": "create_work_order",
        "description": "由缺陷生成维修工单并派发处理人，返回工单编号",
        "inputSchema": {"type": "object", "properties": {
            "defectId": {"type": "integer"},
            "deviceId": {"type": "integer"},
            "title": {"type": "string"},
            "content": {"type": "string"},
            "assignee": {"type": "string"},
            "priority": {"type": "string", "enum": ["LOW", "MIDDLE", "HIGH", "URGENT"]},
        }, "required": ["title"]},
    },
    {
        "name": "kb_search",
        "description": "检索电力配电房运维规程知识库（BM25），返回最相关的规程片段",
        "inputSchema": {"type": "object", "properties": {
            "query": {"type": "string"},
            "topK": {"type": "integer", "minimum": 1, "maximum": 10},
        }, "required": ["query"]},
    },
    {
        "name": "predict_health",
        "description": "设备健康画像与预测性维护：输出劣化趋势、风险分级、剩余安全窗口与维护建议",
        "inputSchema": {"type": "object", "properties": {
            "deviceId": {"type": "integer", "description": "指定设备 ID；为空则对全站在册设备批量画像"},
        }},
    },
    {
        "name": "energy_overview",
        "description": "能耗与双碳总览：今日/本月电量、峰平谷结构、碳排放折算、负荷率与节能建议",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "energy_alerts",
        "description": "主动预警列表：负载/温度越限、设备健康度低、缺陷超期未闭环",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "draft_operation_ticket",
        "description": "AI 拟票：按设备类型与作业内容生成符合五防顺序的操作票步骤草稿（附规程依据）",
        "inputSchema": {"type": "object", "properties": {
            "deviceType": {"type": "string", "enum": ["TRANSFORMER", "SWITCHGEAR", "METER", "CABINET"]},
            "task": {"type": "string", "description": "作业内容，如「停电检修机械连锁」"},
            "deviceId": {"type": "integer", "description": "关联设备 ID，可空"},
        }, "required": ["task"]},
    },
    {
        "name": "check_operation_steps",
        "description": "五防规则校验：对操作票步骤序列逐条核验五防要求，返回逐项通过与说明",
        "inputSchema": {"type": "object", "properties": {
            "steps": {"type": "array", "items": {"type": "string"}},
        }, "required": ["steps"]},
    },
    {
        "name": "similar_defects",
        "description": "相似历史缺陷检索：返回同类缺陷的历史处置方案与处置耗时，辅助快速消缺",
        "inputSchema": {"type": "object", "properties": {
            "defectId": {"type": "integer"},
            "limit": {"type": "integer", "minimum": 1, "maximum": 10},
        }, "required": ["defectId"]},
    },
]


class McpInvoke(BaseModel):
    name: str = Field(..., description="工具名，见 /v1/mcp/tools")
    arguments: Dict[str, Any] = Field(default_factory=dict)


@router.get("/mcp/tools")
def mcp_tools() -> dict:
    """MCP 工具清单：供外部智能体发现本系统的可调用能力。"""
    return {"protocol": "model-context-protocol/tools", "tools": MCP_TOOLS}


@router.post("/mcp/invoke")
def mcp_invoke(req: McpInvoke) -> dict:
    """MCP 工具调用入口：按名称分发到对应后端能力。"""
    args = req.arguments
    if req.name == "query_devices":
        devices = java_client.query_devices(keyword=args.get("keyword") or None)
        return {"ok": True, "result": devices}
    if req.name == "kb_search":
        hits = knowledge_base.search(str(args.get("query", "")), top_k=int(args.get("topK", 3)))
        return {"ok": True, "result": hits}
    if req.name == "report_defect":
        saved = java_client.report_defect(args)
        return {"ok": True, "result": saved}
    if req.name == "create_work_order":
        order = java_client.create_work_order(
            defect_id=args.get("defectId"), device_id=args.get("deviceId"),
            title=str(args.get("title", "")), content=args.get("content"),
            assignee=args.get("assignee"), priority=args.get("priority"),
        )
        return {"ok": True, "result": order}
    if req.name == "predict_health":
        device_id = args.get("deviceId")
        if device_id:
            device = java_client.get_device(int(device_id)) or {}
            defects = java_client.list_device_defects(int(device_id))
            return {"ok": True, "result": forecast_one(device, defects)}
        devices = java_client.query_devices(size=50)
        items = [{"device": d, "defects": java_client.list_device_defects(int(d["id"]))}
                 for d in devices]
        return {"ok": True, "result": forecast_portraits(items)}
    if req.name == "energy_overview":
        return {"ok": True, "result": java_client.energy_overview()}
    if req.name == "energy_alerts":
        return {"ok": True, "result": java_client.energy_alerts()}
    if req.name == "draft_operation_ticket":
        from app.tools.ticket import draft_operation_ticket
        device_id = args.get("deviceId")
        return {"ok": True, "result": draft_operation_ticket(
            args.get("deviceType") or None, str(args.get("task", "停电检修")),
            int(device_id) if device_id not in (None, "") else None)}
    if req.name == "check_operation_steps":
        steps = [str(s) for s in args.get("steps", [])]
        return {"ok": True, "result": java_client.check_ticket_steps(steps)}
    if req.name == "similar_defects":
        return {"ok": True, "result": java_client.similar_defects(
            int(args.get("defectId", 0)), int(args.get("limit", 5)))}
    return {"ok": False, "error": f"未知工具：{req.name}"}


# ---------------- 能力自检（Diagnostics） ----------------
# 把「代码就绪、参数未配」的能力状态变为可一键核验的证据，供前端「系统诊断」页展示。
from app.api.diagnostics import router as _diagnostics_router  # noqa: E402

router.include_router(_diagnostics_router)
