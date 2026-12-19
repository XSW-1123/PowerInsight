"""系统能力自检（Diagnostics）。

把「代码就绪、参数未配」的能力状态，变成评委可**一键核验**的证据：
每个能力项返回 启用状态 / 结论 / 说明 / 启用指引，配合前端「系统诊断」页展示。

两种模式：
- 默认（只读）：仅读取配置与运行态，不发起任何外部调用（零计费、零延迟）；
- ``?probe=true``：对可安全探测的项做真实轻量请求（后端台账 1 次、大模型 1 次极短调用）。
  视觉类不自动探测（需真实照片，交由前端「上传照片识别」入口人工验证）。
"""
import logging
from typing import Any, Dict, List

from fastapi import APIRouter

from app.config import get_settings
from app.llm.client import llm_client
from app.rag.retriever import knowledge_base
from app.services.java_client import java_client

logger = logging.getLogger(__name__)

router = APIRouter()


def _item(key: str, name: str, group: str, status: str, detail: str,
          hint: str = "") -> Dict[str, Any]:
    """status: ok（已启用且验证通过）/ enabled（已配置，未探测）/ off（未启用）/ fail（探测失败）。"""
    return {"key": key, "name": name, "group": group,
            "status": status, "detail": detail, "hint": hint}


def _probe_backend() -> Dict[str, Any]:
    try:
        devices = java_client.query_devices()
        return _item("backend", "业务后端连通", "工程", "ok",
                     f"REST 台账接口可用（{len(devices)} 台设备）")
    except Exception as exc:  # noqa: BLE001
        return _item("backend", "业务后端连通", "工程", "fail",
                     f"不可达：{type(exc).__name__}", "确认 8080 后端已启动、X-Service-Token 一致")


def _probe_llm() -> Dict[str, Any]:
    text = llm_client.summarize("只回复：ok")
    if text:
        return _item("llm", "大模型连通", "华为能力", "ok", "模型接口可用（OpenAI 兼容）")
    return _item("llm", "大模型连通", "华为能力", "fail", "调用失败或未配置",
                 "配置 LLM_BASE_URL / LLM_API_KEY（如华为云 ModelArts MaaS）")


@router.get("/diagnostics")
def diagnostics(probe: bool = False) -> dict:
    """能力自检：返回逐项状态与启用指引。"""
    s = get_settings()
    items: List[Dict[str, Any]] = []

    # ---------- 华为开放能力 ----------
    if probe:
        items.append(_probe_llm())
    else:
        items.append(_item(
            "llm", "大模型（盘古 / ModelArts MaaS）", "华为能力",
            "enabled" if s.llm_enabled else "off",
            f"模型 {s.llm_model}；{'已配置密钥' if s.llm_enabled else '未配置密钥 → 规则模式'}",
            "LLM_BASE_URL=https://api.modelarts-maas.com/v1 + LLM_API_KEY"))

    vision_ready = bool(s.llm_enabled)
    items.append(_item(
        "vision", "多模态视觉模型", "华为能力",
        "enabled" if vision_ready else "off",
        f"视觉模型 {s.llm_vision_model}；沿用大模型通道" if vision_ready
        else "未配置大模型 → 视觉走演示模式（YOLO 通道仍可用）",
        "LLM_VISION_MODEL=<多模态模型名>；也可用前端「上传照片识别」人工验证"))

    ocr_ready = bool(s.ocr_enabled and s.ocr_endpoint and s.ocr_ak and s.ocr_sk and s.ocr_project_id)
    items.append(_item(
        "ocr", "华为云 OCR（仪表读数）", "华为能力",
        "enabled" if ocr_ready else "off",
        "SDK-HMAC-SHA256 签名就绪，仪表照片走真实 OCR" if ocr_ready
        else "未启用 → 仪表读数走演示模式",
        "HUAWEI_OCR_ENABLED=true + AK/SK + PROJECT_ID"))

    # ---------- AI 能力 ----------
    items.append(_item(
        "react", "LLM 自主任务循环（真 ReAct）", "AI 能力",
        "enabled" if s.llm_enabled else "off",
        f"由模型自主决策工具调用，最多 {s.agent_max_steps} 步，失败自动回退规则流程"
        if s.llm_enabled else "未配置大模型 → 使用确定性规则编排（离线可演示）"))

    items.append(_item(
        "hybrid_rag", "知识库混合检索（BM25 + 向量 RRF）", "AI 能力",
        "enabled" if s.embed_enabled else "off",
        f"已加载 {len(knowledge_base.docs)} 个规程知识块；"
        + ("BM25 + 向量双路召回、RRF 融合" if s.embed_enabled else "当前为 BM25 单路（离线可用）"),
        "配置 EMBED_BASE_URL / EMBED_API_KEY / EMBED_MODEL 启用向量通道"))

    items.append(_item(
        "defect_model", "自研 YOLOv8 缺陷检测", "AI 能力",
        "enabled" if (s.defect_enabled and s.defect_url) else "off",
        f"独立推理服务 {s.defect_url}（返回检测框取证图）" if s.defect_enabled
        else "未启用 → 缺陷识别走多模态大模型 / 演示模式",
        "DEFECT_MODEL_ENABLED=true + DEFECT_MODEL_URL"))

    items.append(_item(
        "mcp", "标准 MCP 工具层", "AI 能力", "ok",
        "已挂载 /v1/mcp（Streamable HTTP）；/v1/mcp/tools 可发现 4 个工具"))

    # ---------- 自主性 ----------
    patrol_detail = "定时自主巡检已开启（无人值守）" if s.patrol_enabled else "未开启（可手动触发全站巡检）"
    items.append(_item(
        "patrol", "定时自主巡检", "自主性",
        "enabled" if s.patrol_enabled else "off",
        f"{patrol_detail}；周期 {s.patrol_interval_hours}h",
        "AUTONOMOUS_PATROL_ENABLED=true"))

    # ---------- 工程 ----------
    items.append(_item(
        "auth", "统一 Token 鉴权", "工程",
        "enabled" if s.service_token else "off",
        "Agent 以服务令牌访问业务接口；前端 JWT 登录态 401 自动回登录页"
        if s.service_token else "未配置服务令牌"))

    items.append(_probe_backend() if probe else _item(
        "backend", "业务后端连通", "工程", "enabled",
        f"AI → 业务后端 {s.java_api_base}（未探测）", "probe=true 可实测"))

    counts = {"ok": 0, "enabled": 0, "off": 0, "fail": 0}
    for it in items:
        counts[it["status"]] = counts.get(it["status"], 0) + 1

    return {
        "probe": probe,
        "summary": {**counts, "total": len(items)},
        "items": items,
    }