"""自主任务循环（真 ReAct）：LLM 决策 → 工具执行 → 观察反馈 → 再决策。

设计说明：
- 大模型模式（配置了 LLM）下，用户指令不再走固定意图路由，而是由 LLM 在
  工具清单中自主决定「下一步调用什么」，每一步都产生一条真实轨迹
  （thought = 模型的叙述 / action = 工具名 / observation = 工具返回），
  最终答复以 token 级流式（on_delta）实时吐出；
- 任一环节失败（LLM 不可用、超步数、无最终答复）返回 None，
  由编排器回退到确定性的规则流程，保证离线演示永不失败；
- 工具执行统一捕获异常，把错误作为观察结果回喂模型（自我纠错），
  而不是直接中断任务。
"""
import json
import time
from typing import Any, Callable, Dict, List, Optional

from app.agent import memory as session_memory
from app.agent.actor import current_actor
from app.agent.policy import ToolPolicyError, WRITE_TOOLS, allowed_tools, authorize_tool, validate_args
from app.agent.prompts import REACT_SYSTEM_PROMPT
from app.agent.task_store import args_hash, get_task_store
from app.config import get_settings
from app.labels import defect_cn, device_status_cn, level_cn, priority_cn
from app.llm.client import llm_client
from app.rag.retriever import knowledge_base
from app.services.java_client import java_client
from app.tools.thermal import analyze_thermal
from app.tools.vision import detect_defect, read_meter

# 工具 → 轨迹中呈现的 Agent 标签（多 Agent 叙事与真实分工对应）
AGENT_BY_TOOL = {
    "query_devices": "InspectionSchedulerAgent",
    "get_device": "InspectionSchedulerAgent",
    "vision_detect": "DefectDetectionAgent",
    "thermal_analyze": "DefectDetectionAgent",
    "report_defect": "DefectDetectionAgent",
    "kb_search": "DiagnosisAgent",
    "list_work_orders": "WorkOrderAgent",
    "create_work_order": "WorkOrderAgent",
    "energy_overview": "EnergyAgent",
    "energy_alerts": "EnergyAgent",
    "query_defects": "DefectAgent",
    "query_inspections": "InspectionSchedulerAgent",
    "query_tickets": "TicketAgent",
    "query_dashboard": "DiagnosisAgent",
    "query_shift_log": "HandoverAgent",
    "create_device": "DeviceAgent",
    "update_device": "DeviceAgent",
    "delete_device": "DeviceAgent",
    "update_defect_status": "DefectAgent",
    "cancel_ticket": "TicketAgent",
}

# OpenAI tools 规范的工具声明（交给模型自主选择）
TOOLS_SPEC: List[Dict[str, Any]] = [
    {"type": "function", "function": {
        "name": "query_devices",
        "description": "查询配电房设备台账。需要确定设备 ID、名称、编号、类型、位置、状态或健康度时首先调用。结果最多返回 15 台，total 表示实际匹配总数。",
        "parameters": {"type": "object", "properties": {
            "keyword": {"type": "string", "description": "按设备名称或编号过滤，可空；空值返回前 15 台"},
        }},
    }},
    {"type": "function", "function": {
        "name": "get_device",
        "description": "查询单台设备详情",
        "parameters": {"type": "object", "properties": {
            "device_id": {"type": "integer", "description": "设备 ID"},
        }, "required": ["device_id"]},
    }},
    {"type": "function", "function": {
        "name": "vision_detect",
        "description": "对巡检照片做 AI 视觉识别：缺陷识别（DEFECT）或仪表读数（METER）",
        "parameters": {"type": "object", "properties": {
            "image_url": {"type": "string", "description": "图片地址（URL 或相对路径）"},
            "detect_type": {"type": "string", "enum": ["DEFECT", "METER"]},
        }, "required": ["image_url"]},
    }},
    {"type": "function", "function": {
        "name": "thermal_analyze",
        "description": "对红外测温伪彩图做热点分析：定位最热区域并按规程相对温差判据预分级（一般/严重/危急）",
        "parameters": {"type": "object", "properties": {
            "image_url": {"type": "string", "description": "红外伪彩图地址"},
        }, "required": ["image_url"]},
    }},
    {"type": "function", "function": {
        "name": "kb_search",
        "description": "检索电力配电房运维规程知识库，返回最相关的规程片段（处置建议须引用）",
        "parameters": {"type": "object", "properties": {
            "query": {"type": "string", "description": "中文检索词，如「接地刀闸位置异常 怎么处理」"},
            "top_k": {"type": "integer", "minimum": 1, "maximum": 6},
        }, "required": ["query"]},
    }},
    {"type": "function", "function": {
        "name": "report_defect",
        "description": "把确认的缺陷登记进业务系统。前置条件：已从台账核验 device_id、已对同一 image_url 完成 vision_detect，且缺陷类型一致。该工具先进入人工审批，不会立即写入。",
        "parameters": {"type": "object", "properties": {
            "device_id": {"type": "integer", "description": "已核验的设备台账 ID，不得猜测"},
            "defect_type": {"type": "string", "enum": ["READING_ANOMALY", "RUST", "OIL_LEAK", "SWITCH_MISPLACE"]},
            "defect_level": {"type": "string", "enum": ["GENERAL", "SERIOUS", "CRITICAL"]},
            "description": {"type": "string", "description": "客观、可复核的缺陷描述"},
            "suggestion": {"type": "string", "description": "依据 kb_search 规程给出的处置建议"},
            "image_url": {"type": "string", "description": "与识别结果对应的现场照片地址"},
        }, "required": ["device_id", "defect_type", "defect_level", "description", "image_url"]},
    }},
    {"type": "function", "function": {
        "name": "create_work_order",
        "description": "为已在本轮登记并核验的缺陷创建维修工单。该工具先进入人工审批，不会立即派工。",
        "parameters": {"type": "object", "properties": {
            "defect_id": {"type": "integer", "description": "本轮 report_defect 真实返回的缺陷 ID，不得猜测"},
            "device_id": {"type": "integer", "description": "缺陷关联设备 ID"},
            "title": {"type": "string", "description": "工单标题，如「锈蚀处理：2号高压开关柜」"},
            "content": {"type": "string", "description": "处置要求，应引用规程依据"},
            "assignee": {"type": "string", "description": "处理人姓名，可空则由系统派发"},
            "priority": {"type": "string", "enum": ["LOW", "MIDDLE", "HIGH", "URGENT"]},
        }, "required": ["defect_id", "title"]},
    }},
    {"type": "function", "function": {
        "name": "list_work_orders",
        "description": "查询当前工单列表与状态",
        "parameters": {"type": "object", "properties": {
            "status": {"type": "string", "description": "按状态过滤（CREATED/ASSIGNED/HANDLING/ACCEPTING/CLOSED），可空"},
        }},
    }},
    {"type": "function", "function": {
        "name": "energy_overview",
        "description": "查询能耗与双碳总览：今日/本月电量、峰平谷结构、碳排放折算、当前负荷率与节能建议。用户问能耗/电量/电费/碳排/双碳/节能时使用",
        "parameters": {"type": "object", "properties": {}},
    }},
    {"type": "function", "function": {
        "name": "energy_alerts",
        "description": "查询当前主动预警列表：负载/温度越限、健康度低、缺陷超期未闭环",
        "parameters": {"type": "object", "properties": {}},
    }},
    {"type": "function", "function": {
        "name": "query_defects",
        "description": "按编号、等级、状态或设备查询缺陷台账，返回最近记录。需要了解待处理缺陷、缺陷详情或处置进度时使用。",
        "parameters": {"type": "object", "properties": {
            "defect_id": {"type": "integer", "description": "指定缺陷 ID 时返回该缺陷详情，可空"},
            "defect_level": {"type": "string", "enum": ["GENERAL", "SERIOUS", "CRITICAL"]},
            "status": {"type": "string", "enum": ["OPEN", "HANDLING", "CLOSED"]},
            "device_id": {"type": "integer", "description": "按设备过滤，可空"},
            "limit": {"type": "integer", "minimum": 1, "maximum": 20},
        }},
    }},
    {"type": "function", "function": {
        "name": "query_inspections",
        "description": "查询巡检任务及执行状态。用户询问今天的巡检、待执行/逾期任务或某个人的巡检任务时使用。",
        "parameters": {"type": "object", "properties": {
            "status": {"type": "string", "enum": ["PENDING", "RUNNING", "FINISHED", "OVERDUE"]},
            "assignee": {"type": "string", "description": "执行人姓名，可空"},
            "limit": {"type": "integer", "minimum": 1, "maximum": 20},
        }},
    }},
    {"type": "function", "function": {
        "name": "query_tickets",
        "description": "查询工作票/操作票列表或单张票详情，包括状态、计划时间、操作人与审批人。",
        "parameters": {"type": "object", "properties": {
            "ticket_id": {"type": "integer", "description": "指定票 ID 时返回详情，可空"},
            "ticket_type": {"type": "string", "enum": ["OPERATION", "WORK"]},
            "status": {"type": "string", "enum": ["DRAFT", "ISSUED", "EXECUTING", "FINISHED", "CANCELLED"]},
            "limit": {"type": "integer", "minimum": 1, "maximum": 20},
        }},
    }},
    {"type": "function", "function": {
        "name": "query_dashboard",
        "description": "查询全项目运维总览：设备总数与运行数、健康率、巡检完成率、缺陷数量与分布、未闭环工单数。回答“项目整体情况”时优先使用。",
        "parameters": {"type": "object", "properties": {}},
    }},
    {"type": "function", "function": {
        "name": "query_shift_log",
        "description": "查询今日交接班汇总：巡视、缺陷、工单、环境联动和遗留事项。",
        "parameters": {"type": "object", "properties": {}},
    }},
    {"type": "function", "function": {
        "name": "create_device",
        "description": "新增设备台账。仅 ADMIN 可用，先进入人工审批。设备编号重复会被后端拒绝。",
        "parameters": {"type": "object", "properties": {
            "device_code": {"type": "string", "description": "唯一设备编号，如 TR-01-004"},
            "device_name": {"type": "string", "description": "设备名称，如 4号干式变压器"},
            "device_type": {"type": "string", "enum": ["TRANSFORMER", "SWITCHGEAR", "METER", "CABINET"]},
            "room_code": {"type": "string", "description": "配电房编号，可空"},
            "location": {"type": "string", "description": "安装位置，可空"},
            "rated_params": {"type": "string", "description": "额定参数，可空"},
            "status": {"type": "string", "enum": ["RUNNING", "MAINTENANCE", "OFFLINE"]},
            "health_score": {"type": "integer", "minimum": 0, "maximum": 100},
            "inspect_cycle_days": {"type": "integer", "minimum": 1, "maximum": 3650},
            "remark": {"type": "string"},
        }, "required": ["device_code", "device_name", "device_type"]},
    }},
    {"type": "function", "function": {
        "name": "update_device",
        "description": "修改设备台账。仅 ADMIN 可用，先进入人工审批；只传需要修改的字段。",
        "parameters": {"type": "object", "properties": {
            "device_id": {"type": "integer", "description": "已核验的设备 ID"},
            "device_code": {"type": "string"},
            "device_name": {"type": "string"},
            "device_type": {"type": "string", "enum": ["TRANSFORMER", "SWITCHGEAR", "METER", "CABINET"]},
            "room_code": {"type": "string"},
            "location": {"type": "string"},
            "rated_params": {"type": "string"},
            "status": {"type": "string", "enum": ["RUNNING", "MAINTENANCE", "OFFLINE"]},
            "health_score": {"type": "integer", "minimum": 0, "maximum": 100},
            "inspect_cycle_days": {"type": "integer", "minimum": 1, "maximum": 3650},
            "remark": {"type": "string"},
        }, "required": ["device_id"]},
    }},
    {"type": "function", "function": {
        "name": "delete_device",
        "description": "永久删除设备台账。仅 ADMIN 可用，必须人工审批；存在缺陷、工单或巡检关联时后端会拒绝。",
        "parameters": {"type": "object", "properties": {
            "device_id": {"type": "integer", "description": "已核验的设备 ID"},
        }, "required": ["device_id"]},
    }},
    {"type": "function", "function": {
        "name": "update_defect_status",
        "description": "推进缺陷状态。状态机只允许 OPEN→HANDLING→CLOSED；关闭缺陷仅 ADMIN 可执行，且关联工单必须全部闭环。先进入人工审批。",
        "parameters": {"type": "object", "properties": {
            "defect_id": {"type": "integer", "description": "缺陷 ID"},
            "status": {"type": "string", "enum": ["OPEN", "HANDLING", "CLOSED"]},
        }, "required": ["defect_id", "status"]},
    }},
    {"type": "function", "function": {
        "name": "cancel_ticket",
        "description": "作废工作票/操作票。仅 ADMIN/INSPECTOR 可用，先进入人工审批；仅草稿或已签发票可作废。",
        "parameters": {"type": "object", "properties": {
            "ticket_id": {"type": "integer", "description": "票 ID"},
        }, "required": ["ticket_id"]},
    }},
]


_DEVICE_TYPE_CN = {"TRANSFORMER": "干式变压器", "SWITCHGEAR": "高压开关柜",
                   "METER": "计量电表", "CABINET": "低压配电柜"}
_TICKET_TYPE_CN = {"OPERATION": "操作票", "WORK": "工作票"}
_TICKET_STATUS_CN = {"DRAFT": "草稿", "ISSUED": "已签发", "EXECUTING": "执行中",
                     "FINISHED": "已完成", "CANCELLED": "已作废"}


def _compact_device(dev: Dict[str, Any]) -> Dict[str, Any]:
    keys = ("id", "deviceName", "deviceCode", "deviceType", "roomCode", "location",
            "status", "healthScore", "inspectCycleDays")
    return {k: dev.get(k) for k in keys if dev.get(k) is not None}


def _default_assignee() -> str:
    """动态获取维修处理人（取维修岗第一位），台账不可用时用演示默认。"""
    try:
        repairers = java_client.list_repairers()
        if repairers:
            return str(repairers[0].get("realName") or repairers[0].get("username") or "李维修")
    except Exception:  # noqa: BLE001
        pass
    return "李维修"


def _default_priority(level: str) -> str:
    return {"SERIOUS": "HIGH", "CRITICAL": "URGENT"}.get(level, "MIDDLE")


def _is_demo_image(url: str) -> bool:
    return "/api/demo/" in (url or "") or (url or "").startswith("demo://")


class ReactLoop:
    """单次请求的自主任务循环。"""

    def __init__(self, session, on_delta: Optional[Callable[[str], None]] = None) -> None:
        # session: orchestrator._AgentSession，用于 _record 轨迹与记忆
        self.session = session
        self.on_delta = on_delta
        self.tools_used: List[str] = []
        self._last_narration = ""
        self.actor = current_actor()
        if not hasattr(session, "run_id"):
            session.run_id = None
        if not hasattr(session, "task_status"):
            session.task_status = "COMPLETED"
        if not hasattr(session, "pending_approval"):
            session.pending_approval = None
        self.pending: Optional[Dict[str, Any]] = None
        self.final_answer: Optional[str] = None
        self.vision_evidence: Dict[str, Any] = {}
        self.known_device_ids: set = set()
        self.device_labels: Dict[int, str] = {}
        self.created_defects: set = set()
        last = session_memory.get(session.session_id).get("last_defect") or {}
        if last.get("id"):
            self.created_defects.add(int(last["id"]))

    # ---------------- 工具执行 ----------------

    def _validate_execution(self, name: str, args: Dict[str, Any]) -> Optional[Dict[str, str]]:
        """写操作进入审批前也做完整预检，避免让用户批准一个必然失败的动作。"""
        if name == "report_defect":
            device_id = int(args.get("device_id", 0) or 0)
            if device_id not in self.known_device_ids:
                return {"error": "DEVICE_NOT_VERIFIED: 必须先通过设备台账核验 device_id"}
            url = str(args.get("image_url") or "")
            evidence = self.vision_evidence.get(url)
            if not evidence or evidence.get("defectType") != args.get("defect_type"):
                return {"error": "EVIDENCE_REQUIRED: 必须先对同一图片完成缺陷识别"}
            if evidence.get("simulated") and not get_settings().demo_auto_defects:
                return {"error": "DEMO_EVIDENCE_FORBIDDEN: 演示识别不能登记真实缺陷"}
            if float(evidence.get("confidence", 0) or 0) < 0.65:
                return {"error": "LOW_CONFIDENCE: 视觉证据置信度不足，需人工复核"}
        if name == "create_work_order" and int(args.get("defect_id", 0) or 0) not in self.created_defects:
            return {"error": "DEFECT_NOT_VERIFIED: 工单必须关联本次已核验的缺陷主键"}
        if name == "create_device":
            existing = java_client.query_devices(keyword=str(args.get("device_code") or ""))
            if any(str(d.get("deviceCode") or "") == str(args.get("device_code") or "")
                   for d in existing):
                return {"error": "DEVICE_CODE_EXISTS: 设备编号已存在"}
            return None
        if name in ("update_device", "delete_device"):
            device_id = int(args.get("device_id", 0) or 0)
            if device_id not in self.known_device_ids:
                return {"error": "DEVICE_NOT_VERIFIED: 必须先通过设备台账核验 device_id"}
            device = java_client.get_device(device_id)
            if not device:
                return {"error": "DEVICE_NOT_FOUND: 设备不存在"}
            if name == "update_device":
                changed = self._device_payload(args)
                if not changed:
                    return {"error": "NO_CHANGES: 未提供需要修改的设备字段"}
            else:
                profile = java_client.get_device_profile(device_id)
                related = {key: len(profile.get(key) or [])
                           for key in ("defects", "workOrders", "inspections")}
                if any(related.values()):
                    return {"error": "DEVICE_HAS_HISTORY: 设备存在缺陷、工单或巡检记录，不能删除"}
            return None
        if name == "update_defect_status":
            defect_id = int(args.get("defect_id", 0) or 0)
            defect = java_client.get_defect(defect_id)
            if not defect:
                return {"error": "DEFECT_NOT_FOUND: 缺陷不存在"}
            expected = {"OPEN": "HANDLING", "HANDLING": "CLOSED"}.get(str(defect.get("status")))
            if args.get("status") != expected:
                return {"error": f"INVALID_TRANSITION: 当前 {defect.get('status')} 只能流转到 {expected or '无'}"}
            return None
        if name == "cancel_ticket":
            ticket = java_client.get_ticket(int(args.get("ticket_id", 0) or 0))
            if not ticket:
                return {"error": "TICKET_NOT_FOUND: 票不存在"}
            if ticket.get("status") not in ("DRAFT", "ISSUED"):
                return {"error": "INVALID_TICKET_STATE: 仅草稿或已签发票可以作废"}
        return None

    def _execute(self, name: str, args: Dict[str, Any]) -> Any:
        """执行已授权工具；所有异常转为错误观察结果回喂模型（自我纠错）。"""
        try:
            authorize_tool(self.actor, name, args)
            validate_args(name, args, get_settings().demo_auto_defects,
                          getattr(get_settings(), "vision_url_allowlist", ""))
            validation_error = self._validate_execution(name, args)
            if validation_error:
                return validation_error
            if name == "query_devices":
                devices = java_client.query_devices(keyword=args.get("keyword") or None)
                for device in devices[:15]:
                    if device.get("id"):
                        device_id = int(device["id"])
                        self.known_device_ids.add(device_id)
                        self.device_labels[device_id] = str(device.get("deviceName") or f"设备 {device_id}")
                return {"total": len(devices), "devices": [_compact_device(d) for d in devices[:15]]}
            if name == "get_device":
                dev = java_client.get_device(int(args["device_id"]))
                if dev and dev.get("id"):
                    device_id = int(dev["id"])
                    self.known_device_ids.add(device_id)
                    self.device_labels[device_id] = str(dev.get("deviceName") or f"设备 {device_id}")
                return _compact_device(dev or {}) or {"error": "设备不存在"}
            if name == "vision_detect":
                url = str(args.get("image_url", ""))
                if str(args.get("detect_type", "DEFECT")).upper() == "METER":
                    result = read_meter(url)
                else:
                    result = detect_defect(url)
                self.vision_evidence[url] = result
                return result
            if name == "thermal_analyze":
                return analyze_thermal(str(args.get("image_url", "")))
            if name == "kb_search":
                hits, _ = knowledge_base.search_with_rewrite(
                    str(args.get("query", "")), top_k=int(args.get("top_k") or 3))
                return [{"title": h["title"], "content": h["content"][:260]} for h in hits]
            if name == "report_defect":
                saved = java_client.report_defect({
                    "deviceId": args.get("device_id"),
                    "defectType": args.get("defect_type"),
                    "defectLevel": args.get("defect_level"),
                    "source": "DEMO" if _is_demo_image(str(args.get("image_url") or "")) else "AI",
                    "imageUrl": args.get("image_url"),
                    "aiConfidence": (self.vision_evidence.get(str(args.get("image_url") or "")) or {}).get("confidence"),
                    "description": args.get("description", ""),
                    "suggestion": args.get("suggestion", ""),
                })
                if saved.get("id"):
                    self.created_defects.add(int(saved["id"]))
                    session_memory.update(self.session.session_id, last_defect={
                        "id": saved.get("id"), "no": saved.get("defectNo"),
                        "type": args.get("defect_type"), "level": args.get("defect_level"),
                        "description": args.get("description", ""),
                    })
                return saved
            if name == "create_work_order":
                order = java_client.create_work_order(
                    defect_id=args.get("defect_id"), device_id=args.get("device_id"),
                    title=str(args.get("title", "")), content=args.get("content"),
                    assignee=args.get("assignee") or None,
                    priority=args.get("priority") or "MIDDLE",
                )
                if order.get("orderNo"):
                    session_memory.update(self.session.session_id, last_order={
                        "no": order.get("orderNo"), "title": args.get("title", ""),
                        "assignee": args.get("assignee") or _default_assignee(),
                    })
                return order
            if name == "list_work_orders":
                orders = java_client.list_work_orders(args.get("status") or None,
                                                      args.get("assignee") or None)
                keys = ("id", "orderNo", "title", "status", "priority", "assignee")
                return [{"total": len(orders),
                         "orders": [{k: o.get(k) for k in keys} for o in orders[:10]]}]
            if name == "query_defects":
                limit = min(int(args.get("limit") or 10), 20)
                if args.get("defect_id"):
                    d = java_client.get_defect(int(args["defect_id"]))
                    keys = ("id", "defectNo", "deviceId", "defectType", "defectLevel", "status",
                            "source", "description", "suggestion", "imageUrl", "createTime")
                    return {k: d.get(k) for k in keys if d.get(k) is not None}
                page = java_client.list_defects(args.get("defect_level"), args.get("status"),
                                                args.get("device_id"), size=limit)
                keys = ("id", "defectNo", "deviceId", "defectType", "defectLevel", "status",
                        "source", "description", "createTime")
                return {"total": page.get("total", 0),
                        "defects": [{k: d.get(k) for k in keys if d.get(k) is not None}
                                    for d in (page.get("records") or [])[:limit]]}
            if name == "query_inspections":
                limit = min(int(args.get("limit") or 10), 20)
                page = java_client.list_inspections(args.get("status"), args.get("assignee"), size=limit)
                keys = ("id", "taskNo", "deviceId", "planDate", "assignee", "status",
                        "startTime", "endTime")
                return {"total": page.get("total", 0),
                        "tasks": [{k: t.get(k) for k in keys if t.get(k) is not None}
                                  for t in (page.get("records") or [])[:limit]]}
            if name == "query_tickets":
                limit = min(int(args.get("limit") or 10), 20)
                if args.get("ticket_id"):
                    t = java_client.get_ticket(int(args["ticket_id"]))
                    keys = ("id", "ticketNo", "ticketType", "deviceId", "workOrderId", "title",
                            "status", "operatorName", "guardian", "issuer", "permitter",
                            "plannedStart", "plannedEnd", "fiveCheck")
                    return {k: t.get(k) for k in keys if t.get(k) is not None}
                page = java_client.list_tickets(args.get("ticket_type"), args.get("status"), size=limit)
                keys = ("id", "ticketNo", "ticketType", "deviceId", "title", "status",
                        "operatorName", "plannedStart", "plannedEnd")
                return {"total": page.get("total", 0),
                        "tickets": [{k: t.get(k) for k in keys if t.get(k) is not None}
                                    for t in (page.get("records") or [])[:limit]]}
            if name == "query_dashboard":
                overview = java_client.dashboard_overview()
                keys = ("deviceTotal", "deviceRunning", "avgHealthScore", "healthyRate",
                        "inspectionTotal", "inspectionFinished", "inspectionCompletionRate",
                        "defectTotal", "defectByType", "defectByLevel", "defectOpen",
                        "orderUnclosed")
                return {k: overview.get(k) for k in keys if overview.get(k) is not None}
            if name == "query_shift_log":
                log = java_client.shift_log_today()
                return {k: v for k, v in log.items()
                        if k in ("date", "shift", "inspections", "defects", "workOrders",
                                 "environment", "pendingItems", "summary")}
            if name == "create_device":
                payload = self._device_payload(args, include_none=False)
                return java_client.create_device(payload)
            if name == "update_device":
                current = java_client.get_device(int(args["device_id"]))
                if not current:
                    return {"error": "设备不存在"}
                fields = ("deviceCode", "deviceName", "deviceType", "roomCode", "location",
                          "ratedParams", "installDate", "status", "healthScore",
                          "inspectCycleDays", "nextInspectDate", "remark")
                merged = {k: current.get(k) for k in fields if current.get(k) is not None}
                merged.update(self._device_payload(args, include_none=False))
                merged["id"] = int(args["device_id"])
                java_client.update_device(merged)
                return {"ok": True, "deviceId": int(args["device_id"]),
                        "deviceName": merged.get("deviceName")}
            if name == "delete_device":
                java_client.delete_device(int(args["device_id"]))
                return {"ok": True, "deletedDeviceId": int(args["device_id"])}
            if name == "update_defect_status":
                java_client.update_defect_status(int(args["defect_id"]), str(args["status"]))
                return {"ok": True, "defectId": int(args["defect_id"]),
                        "status": str(args["status"])}
            if name == "cancel_ticket":
                java_client.cancel_ticket(int(args["ticket_id"]))
                return {"ok": True, "ticketId": int(args["ticket_id"]), "status": "CANCELLED"}
            if name == "energy_overview":
                o = java_client.energy_overview()
                keys = ("todayKwh", "monthKwh", "carbonTodayKg", "carbonMonthKg",
                        "treesEquiv", "loadRateNow", "nowKw", "capacityKw",
                        "peakKwh", "flatKwh", "valleyKwh", "peakValleyRatio")
                out = {k: o.get(k) for k in keys if o.get(k) is not None}
                out["suggestions"] = [s.get("title") for s in (o.get("suggestions") or [])]
                return out
            if name == "energy_alerts":
                alerts = java_client.energy_alerts()
                keys = ("level", "type", "deviceName", "detail", "suggestion")
                return {"total": len(alerts),
                        "alerts": [{k: a.get(k) for k in keys} for a in alerts[:10]]}
            return {"error": f"未知工具：{name}"}
        except Exception as exc:  # noqa: BLE001 - 错误作为观察回喂，不中断任务
            return {"error": f"{type(exc).__name__}: {exc}"}

    def _run_tool(self, name: str, args: Dict[str, Any]) -> Any:
        t0 = time.perf_counter()
        try:
            authorize_tool(self.actor, name, args)
            validate_args(name, args, get_settings().demo_auto_defects,
                          getattr(get_settings(), "vision_url_allowlist", ""))
            validation_error = self._validate_execution(name, args)
            if validation_error:
                result = validation_error
            elif name in WRITE_TOOLS:
                result = self._create_pending_approval(name, args)
            else:
                result = self._execute(name, args)
        except ToolPolicyError as exc:
            result = {"error": f"{exc.code}: {exc.message}"}
        except Exception as exc:  # noqa: BLE001
            result = {"error": f"{type(exc).__name__}: {exc}"}
        duration_ms = int((time.perf_counter() - t0) * 1000)
        self.tools_used.append(name)
        thought = self._last_narration or f"决定调用 {name} 获取所需信息"
        obs = result
        if isinstance(result, dict) and result.get("defectType"):
            obs = {**result, "defectTypeCn": defect_cn(str(result["defectType"]))}
        self.session._record(
            AGENT_BY_TOOL.get(name, "PlannerAgent"), thought,
            action=name, action_input=args,
            observation=json.loads(json.dumps(obs, ensure_ascii=False, default=str)) if obs is not None else None,
            duration_ms=duration_ms,
        )
        return result

    @staticmethod
    def _device_payload(args: Dict[str, Any], include_none: bool = False) -> Dict[str, Any]:
        pairs = (
            ("device_code", "deviceCode"), ("device_name", "deviceName"),
            ("device_type", "deviceType"), ("room_code", "roomCode"),
            ("location", "location"), ("rated_params", "ratedParams"),
            ("status", "status"), ("health_score", "healthScore"),
            ("inspect_cycle_days", "inspectCycleDays"), ("remark", "remark"),
        )
        payload: Dict[str, Any] = {}
        for arg_key, api_key in pairs:
            if arg_key in args and (args[arg_key] is not None or include_none):
                payload[api_key] = args[arg_key]
        return payload

    def _device_label(self, device_id: Any) -> str:
        try:
            key = int(device_id)
        except (TypeError, ValueError):
            return "未关联设备"
        if key in self.device_labels:
            return self.device_labels[key]
        try:
            device = java_client.get_device(key)
            if device and device.get("id"):
                self.known_device_ids.add(key)
                self.device_labels[key] = str(device.get("deviceName") or f"设备 {key}")
                return self.device_labels[key]
        except Exception:  # noqa: BLE001 - 审批上下文增强失败不阻断冻结动作
            pass
        return f"设备 {key}"

    def _create_pending_approval(self, name: str, args: Dict[str, Any]) -> Dict[str, Any]:
        """高风险写操作只落待审批，不执行；用户确认后以同一参数执行。"""
        if not self.session.run_id:
            raise ToolPolicyError("RUN_NOT_PERSISTED", "任务未持久化，不能创建审批")
        if name == "report_defect":
            evidence = self.vision_evidence.get(str(args.get("image_url") or "")) or {}
            confidence = evidence.get("confidence")
            confidence_text = f"{float(confidence) * 100:.0f}%" if confidence is not None else "未提供"
            summary = (f"待审批：为设备 {args.get('device_id')} 登记"
                       f"{args.get('defect_level')} 缺陷 {args.get('defect_type')}，"
                       f"证据图片 {args.get('image_url')}。确认后才会写入缺陷台账。")
            display = {
                "action": "登记设备缺陷",
                "device": self._device_label(args.get("device_id")),
                "fields": [
                    {"label": "缺陷类型", "value": defect_cn(str(args.get("defect_type") or ""))},
                    {"label": "缺陷等级", "value": level_cn(str(args.get("defect_level") or ""))},
                    {"label": "识别置信度", "value": confidence_text},
                ],
                "description": str(args.get("description") or ""),
                "suggestion": str(args.get("suggestion") or ""),
                "imageUrl": str(args.get("image_url") or ""),
                "consequence": "批准后将写入缺陷台账并进入后续处置流程；拒绝不会产生任何写入。",
            }
        elif name == "create_work_order":
            last = session_memory.get(self.session.session_id).get("last_defect") or {}
            defect_no = last.get("no") if last.get("id") == args.get("defect_id") else None
            fields = [
                {"label": "处理人", "value": str(args.get("assignee") or "系统派发")},
                {"label": "优先级", "value": priority_cn(str(args.get("priority") or "MIDDLE"))},
            ]
            if defect_no:
                fields.insert(0, {"label": "关联缺陷", "value": str(defect_no)})
            summary = (f"待审批：为缺陷 {args.get('defect_id')} 创建工单"
                       f"「{args.get('title')}」，处理人 {args.get('assignee') or '系统派发'}。"
                       "确认后才会创建工单并通知处理人。")
            display = {
                "action": "创建并派发维修工单",
                "title": str(args.get("title") or ""),
                "fields": fields,
                "description": str(args.get("content") or ""),
                "consequence": "批准后将创建维修工单并向处理人推送通知；拒绝不会派工。",
            }
        elif name == "create_device":
            code = str(args.get("device_code") or "")
            name_cn = str(args.get("device_name") or "")
            type_cn = _DEVICE_TYPE_CN.get(str(args.get("device_type")), str(args.get("device_type") or ""))
            fields = [
                {"label": "设备编号", "value": code},
                {"label": "设备类型", "value": type_cn},
                {"label": "初始状态", "value": device_status_cn(str(args.get("status") or "RUNNING"))},
            ]
            summary = f"待审批：新增设备台账「{name_cn}」（{code}，{type_cn}）。确认后才会创建。"
            display = {
                "action": "新增设备台账",
                "device": name_cn,
                "fields": fields,
                "description": str(args.get("location") or args.get("remark") or ""),
                "consequence": "批准后将创建新的设备主数据；设备编号重复会被后端拒绝。",
            }
        elif name == "update_device":
            current = {}
            try:
                current = java_client.get_device(int(args.get("device_id"))) or {}
            except Exception:  # noqa: BLE001 - 审批展示降级
                current = {}
            api_to_arg = {
                "deviceCode": "device_code", "deviceName": "device_name",
                "deviceType": "device_type", "roomCode": "room_code",
                "location": "location", "ratedParams": "rated_params",
                "status": "status", "healthScore": "health_score",
                "inspectCycleDays": "inspect_cycle_days", "remark": "remark",
            }
            labels = {"deviceCode": "设备编号", "deviceName": "设备名称", "deviceType": "设备类型",
                      "roomCode": "配电房编号", "location": "安装位置", "ratedParams": "额定参数",
                      "status": "设备状态", "healthScore": "健康度", "inspectCycleDays": "巡检周期",
                      "remark": "备注"}
            fields = []
            for api_key, arg_key in api_to_arg.items():
                if arg_key not in args or args.get(arg_key) is None:
                    continue
                before = current.get(api_key, "—")
                after = args.get(arg_key)
                if str(before) != str(after):
                    fields.append({"label": labels[api_key], "value": f"{before} → {after}"})
            summary = f"待审批：修改设备 {args.get('device_id')} 的台账字段。确认后才会更新。"
            display = {
                "action": "修改设备台账",
                "device": self._device_label(args.get("device_id")),
                "fields": fields,
                "description": "仅应用上方列出的字段变更，未列出的字段保持不变。",
                "consequence": "批准后将更新设备主数据；编号冲突会被后端拒绝。",
            }
        elif name == "delete_device":
            summary = f"待审批：永久删除设备 {args.get('device_id')} 的台账记录。"
            display = {
                "action": "永久删除设备台账",
                "device": self._device_label(args.get("device_id")),
                "fields": [{"label": "影响范围", "value": "设备主数据永久删除"}],
                "description": "设备存在缺陷、工单或巡检记录时，后端会拒绝删除。",
                "consequence": "批准后该设备将从台账移除，操作不可撤销；拒绝不会删除任何数据。",
            }
        elif name == "update_defect_status":
            defect = {}
            try:
                defect = java_client.get_defect(int(args.get("defect_id"))) or {}
            except Exception:  # noqa: BLE001
                defect = {}
            target = str(args.get("status") or "")
            summary = f"待审批：将缺陷 {args.get('defect_id')} 状态改为 {target}。"
            display = {
                "action": "推进缺陷状态",
                "title": str(defect.get("defectNo") or f"缺陷 {args.get('defect_id')}"),
                "fields": [
                    {"label": "当前状态", "value": str(defect.get("status") or "—")},
                    {"label": "目标状态", "value": target},
                ],
                "description": str(defect.get("description") or ""),
                "consequence": "批准后按缺陷状态机流转；跳步或关闭条件不满足时后端会拒绝。",
            }
        elif name == "cancel_ticket":
            ticket = {}
            try:
                ticket = java_client.get_ticket(int(args.get("ticket_id"))) or {}
            except Exception:  # noqa: BLE001
                ticket = {}
            summary = f"待审批：作废票 {ticket.get('ticketNo') or args.get('ticket_id')}。"
            display = {
                "action": "作废工作票 / 操作票",
                "title": str(ticket.get("title") or f"票 {args.get('ticket_id')}"),
                "fields": [
                    {"label": "票号", "value": str(ticket.get("ticketNo") or args.get("ticket_id"))},
                    {"label": "票类型", "value": _TICKET_TYPE_CN.get(str(ticket.get("ticketType")), "—")},
                    {"label": "当前状态", "value": _TICKET_STATUS_CN.get(str(ticket.get("status")), "—")},
                ],
                "consequence": "批准后票面作废，不能继续签发或执行；拒绝不会改变票状态。",
            }
        else:
            summary = f"待审批：执行 {name}。"
            display = {"action": name, "consequence": "批准后将按冻结参数执行。"}
        approval = get_task_store().create_approval(self.session.run_id, name, args, summary, self.actor)
        self.pending = {**approval, "runId": self.session.run_id, "tool": name,
                        "summary": summary, "display": display}
        self.session.pending_approval = self.pending
        self.session.task_status = "WAITING_APPROVAL"
        return {"approvalRequired": True, "approvalId": approval["id"],
                "status": "WAITING_APPROVAL", "summary": summary, "notExecuted": True}

    # ---------------- 主循环 ----------------

    def execute_approved(self, approval: Dict[str, Any]) -> Dict[str, Any]:
        """用审批中的原参数执行，不从模型重新取参数；重启后可从持久轨迹恢复证据。"""
        self.session.run_id = approval["run_id"]
        self.session.pending_approval = None
        self.pending = None
        if (approval.get("tool") in ("report_defect", "update_device", "delete_device")
                and approval.get("args", {}).get("device_id")):
            self.known_device_ids.add(int(approval["args"]["device_id"]))
        if args_hash(approval["args"]) != approval.get("args_hash"):
            self.session.task_status = "FAILED"
            get_task_store().update_status(self.session.run_id, "FAILED", "审批参数完整性校验失败")
            return {"error": "APPROVAL_TAMPERED: 审批参数完整性校验失败"}
        self.actor = current_actor()
        steps = get_task_store().list_steps(self.session.run_id)
        self.session.step = max((int(s.get("step_no") or 0) for s in steps), default=0)
        for step in steps:
            obs = step.get("observation_json")
            if not obs:
                continue
            try:
                data = json.loads(obs)
            except Exception:
                continue
            if step.get("action") == "vision_detect" and isinstance(data, dict):
                try:
                    action_input = json.loads(step.get("action_input_json") or "{}")
                except (TypeError, json.JSONDecodeError):
                    action_input = {}
                url = str(action_input.get("image_url") or action_input.get("imageUrl") or "")
                if url:
                    self.vision_evidence[url] = data
            if step.get("action") in ("report_defect", "report_defect_approved") and isinstance(data, dict) and data.get("id"):
                self.created_defects.add(int(data["id"]))
        result = self._execute(approval["tool"], approval["args"])
        if isinstance(result, dict) and result.get("error"):
            self.session.task_status = "FAILED"
            get_task_store().update_status(self.session.run_id, "FAILED", str(result["error"]))
        else:
            self.session.task_status = "COMPLETED"
            get_task_store().update_status(self.session.run_id, "COMPLETED")
        self.session._record(
            AGENT_BY_TOOL.get(approval["tool"], "PlannerAgent"),
            f"用户审批通过，按原参数执行 {approval['tool']}",
            action=approval["tool"] + "_approved",
            action_input=approval["args"], observation=result,
        )
        run = get_task_store().get_run(self.session.run_id) or {}
        messages = get_task_store().get_conversation(self.session.run_id)
        if (not (isinstance(result, dict) and result.get("error"))
                and run.get("mode") == "REACT_TOOL_CALLING" and messages):
            tool_call_id = ""
            for msg in reversed(messages):
                if msg.get("role") != "assistant":
                    continue
                for call in msg.get("tool_calls") or []:
                    if call.get("function", {}).get("name") == approval["tool"]:
                        tool_call_id = str(call.get("id") or "")
                        break
                if tool_call_id:
                    break
            messages.append({"role": "tool", "tool_call_id": tool_call_id,
                             "content": json.dumps(result, ensure_ascii=False, default=str)})
            self.session.task_status = "RUNNING"
            get_task_store().update_status(self.session.run_id, "RUNNING")
            self.final_answer = self._drive(messages)
        return result

    def run(self, message: str, history: List[Dict[str, str]],
            device_id: Optional[int], role: str = "值班员") -> Optional[str]:
        """执行自主任务循环；成功返回最终答复文本，失败返回 None（回退规则流程）。"""
        if not self.session.run_id:
            self.session.run_id = get_task_store().create_run(
                self.session.session_id, self.actor, "REACT_TOOL_CALLING")
        else:
            get_task_store().update_mode(self.session.run_id, "REACT_TOOL_CALLING")
        self.session.task_status = "RUNNING"
        self.session._record("PlannerAgent", "进入自主规划模式：由大模型决定工具调用序列，逐步执行直至任务完成",
                             "plan_autonomous", {"maxSteps": get_settings().agent_max_steps,
                                                 "runId": self.session.run_id})
        device_hint = f"（用户在本次请求中指定设备 ID：{device_id}）" if device_id else ""
        if device_id:
            self.known_device_ids.add(int(device_id))
        messages: List[Dict[str, Any]] = [
            {"role": "system", "content": REACT_SYSTEM_PROMPT.format(
                role=(f"{self.actor.real_name}（{self.actor.role}）"
                      if self.actor.delegated else role),
                date=time.strftime("%Y-%m-%d"),
                maxSteps=get_settings().agent_max_steps)},
        ]
        for h in history[-6:]:
            if str(h.get("role", "")) in ("user", "assistant") and h.get("content"):
                messages.append({"role": str(h["role"]), "content": str(h["content"])})
        messages.append({"role": "user", "content": f"{message}{device_hint}"})

        return self._drive(messages)

    def _drive(self, messages: List[Dict[str, Any]]) -> Optional[str]:
        """驱动/续跑模型循环；每个断点都持久化，审批后无需重新识别或重复写库。"""
        for step in range(get_settings().agent_max_steps):
            get_task_store().save_conversation(self.session.run_id, messages)
            self._last_narration = ""
            result = llm_client.chat_stream(
                messages, temperature=0.2, tools=allowed_tools(self.actor, TOOLS_SPEC),
                on_text=self._on_text,
            )
            if result is None:
                self.session.task_status = "FAILED"
                get_task_store().update_status(self.session.run_id, "FAILED", "模型调用失败")
                return None
            calls = result.get("tool_calls") or []
            if not calls:
                final = (result.get("content") or "").strip()
                if not final:
                    self.session.task_status = "FAILED"
                    get_task_store().update_status(self.session.run_id, "FAILED", "模型未给出最终答复")
                    return None
                self.session.task_status = "COMPLETED"
                get_task_store().update_status(self.session.run_id, "COMPLETED")
                self.session._record("PlannerAgent", "任务完成，汇总工具观察结果给出最终答复",
                                     "final_answer", {"steps": step + 1})
                self.final_answer = final
                return final

            narration = result.get("content") or ""
            raw_calls = [{"id": c["id"], "type": "function", "function": {
                "name": c["name"], "arguments": json.dumps(c["arguments"], ensure_ascii=False),
            }} for c in calls]
            messages.append({"role": "assistant", "content": narration or None, "tool_calls": raw_calls})
            for call_index, call in enumerate(calls):
                args = call.get("arguments")
                if not isinstance(args, dict):
                    args = {}
                observation = self._run_tool(call["name"], args)
                if self.pending:
                    # OpenAI 协议要求每个 tool_call 都有响应；未执行的并行调用明确标记，
                    # 续跑时由模型重新决策，绝不能假装已经执行。
                    for skipped in calls[call_index + 1:]:
                        messages.append({"role": "tool", "tool_call_id": skipped.get("id") or "",
                                         "content": json.dumps({"error": "NOT_EXECUTED_PENDING_APPROVAL"},
                                                               ensure_ascii=False)})
                    get_task_store().save_conversation(self.session.run_id, messages)
                    self.final_answer = self.pending["summary"]
                    return self.final_answer
                if isinstance(observation, dict) and str(observation.get("error", "")).startswith("UNKNOWN_TOOL"):
                    self.session.task_status = "FAILED"
                    get_task_store().update_status(self.session.run_id, "FAILED", observation["error"])
                    return f"工具调用被策略拒绝：{observation['error']}"
                messages.append({"role": "tool", "tool_call_id": call.get("id") or "",
                                 "content": json.dumps(observation, ensure_ascii=False, default=str)})
        self.session.task_status = "FAILED"
        get_task_store().update_status(self.session.run_id, "FAILED", "超出工具调用步数预算")
        return None  # 超出步数预算，回退规则流程

    def _on_text(self, piece: str) -> None:
        self._last_narration += piece
        if self.on_delta is not None:
            try:
                self.on_delta(piece)
            except Exception:  # noqa: BLE001 - 推送失败不影响编排
                pass
