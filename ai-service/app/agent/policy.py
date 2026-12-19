"""生产级 Agent 工具策略：白名单、角色权限、证据与高风险动作判定。

授权规则在模型之外执行，不能靠提示词约束。未知工具、越权工具、演示证据、
缺少设备/缺陷主键、缺少有效现场视觉证据全部失败关闭。
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Dict, Optional, Set
from urllib.parse import urlparse

from app.agent.actor import Actor

READ_TOOLS = frozenset({
    "query_devices", "get_device", "vision_detect", "thermal_analyze",
    "kb_search", "list_work_orders", "energy_overview", "energy_alerts",
    "query_defects", "query_inspections", "query_tickets", "query_dashboard",
    "query_shift_log",
})
WRITE_TOOLS = frozenset({
    "report_defect", "create_work_order",
    "create_device", "update_device", "delete_device",
    "update_defect_status", "cancel_ticket",
})
WRITE_ROLES = frozenset({"ADMIN", "INSPECTOR", "AGENT"})
READ_ROLES = frozenset({"ADMIN", "INSPECTOR", "REPAIRER", "AGENT", "DELEGATED"})
WRITE_ROLE_RULES = {
    "report_defect": WRITE_ROLES,
    "create_work_order": WRITE_ROLES,
    "create_device": frozenset({"ADMIN"}),
    "update_device": frozenset({"ADMIN"}),
    "delete_device": frozenset({"ADMIN"}),
    "update_defect_status": frozenset({"ADMIN", "INSPECTOR", "REPAIRER"}),
    "cancel_ticket": frozenset({"ADMIN", "INSPECTOR"}),
}


@dataclass(frozen=True)
class ToolPolicyError(Exception):
    code: str
    message: str

    def __str__(self) -> str:
        return self.message


def allowed_tools(actor: Actor, tools_spec: list) -> list:
    """模型只拿到当前角色允许的工具，避免诱导模型尝试越权操作。"""
    allowed = READ_TOOLS if actor.role in READ_ROLES else frozenset()
    allowed = allowed | frozenset(
        name for name, roles in WRITE_ROLE_RULES.items() if actor.role in roles)
    return [t for t in tools_spec if t.get("function", {}).get("name") in allowed]


def authorize_tool(actor: Actor, name: str, args: Dict[str, Any]) -> None:
    if name in READ_TOOLS:
        if actor.role not in READ_ROLES:
            raise ToolPolicyError("ROLE_FORBIDDEN", "当前角色不能调用只读工具")
        return
    if name in WRITE_TOOLS:
        allowed_roles = WRITE_ROLE_RULES.get(name, frozenset())
        if actor.role not in allowed_roles:
            raise ToolPolicyError("ROLE_FORBIDDEN", "当前角色无权执行该业务写入")
        if name == "update_defect_status" and args.get("status") == "CLOSED" \
                and actor.role != "ADMIN":
            raise ToolPolicyError("ROLE_FORBIDDEN", "关闭缺陷仅管理员可执行")
        return
    raise ToolPolicyError("UNKNOWN_TOOL", f"未注册的工具不允许执行：{name}")


def validate_args(name: str, args: Dict[str, Any], demo_auto_defects: bool,
                  vision_url_allowlist: str = "") -> None:
    if not isinstance(args, dict):
        raise ToolPolicyError("INVALID_ARGS", "工具参数必须为对象")
    for key, value in args.items():
        if isinstance(value, str) and len(value) > 4000:
            raise ToolPolicyError("INVALID_ARGS", f"参数 {key} 超长")
    for key in ("device_id", "defect_id", "ticket_id"):
        if key in args and args[key] is not None:
            value = args[key]
            if isinstance(value, bool) or not isinstance(value, int) or value <= 0:
                raise ToolPolicyError("INVALID_ARGS", f"{key} 必须为正整数")
    for key in ("health_score", "inspect_cycle_days", "limit"):
        if key in args and args[key] is not None:
            value = args[key]
            if isinstance(value, bool) or not isinstance(value, int):
                raise ToolPolicyError("INVALID_ARGS", f"{key} 必须为整数")
    if args.get("health_score") is not None and not 0 <= args["health_score"] <= 100:
        raise ToolPolicyError("INVALID_ARGS", "health_score 必须在 0~100")
    if args.get("inspect_cycle_days") is not None and not 1 <= args["inspect_cycle_days"] <= 3650:
        raise ToolPolicyError("INVALID_ARGS", "inspect_cycle_days 必须在 1~3650")
    if args.get("limit") is not None and not 1 <= args["limit"] <= 20:
        raise ToolPolicyError("INVALID_ARGS", "limit 必须在 1~20")
    if name in ("create_device", "update_device", "delete_device"):
        for key, max_len in (("device_code", 64), ("device_name", 128),
                             ("room_code", 64), ("location", 128),
                             ("rated_params", 255), ("remark", 500)):
            if args.get(key) is not None and len(str(args[key])) > max_len:
                raise ToolPolicyError("INVALID_ARGS", f"{key} 超过长度限制 {max_len}")
        if args.get("device_type") not in (None, "TRANSFORMER", "SWITCHGEAR", "METER", "CABINET"):
            raise ToolPolicyError("INVALID_DEVICE_TYPE", "设备类型不合法")
        if args.get("status") not in (None, "RUNNING", "MAINTENANCE", "OFFLINE"):
            raise ToolPolicyError("INVALID_DEVICE_STATUS", "设备状态不合法")
    if name == "create_device":
        if not args.get("device_code") or not args.get("device_name") or not args.get("device_type"):
            raise ToolPolicyError("DEVICE_FIELDS_REQUIRED", "新增设备必须提供编号、名称与类型")
    if name == "update_device" and not args.get("device_id"):
        raise ToolPolicyError("DEVICE_REQUIRED", "修改设备必须提供 device_id")
    if name == "delete_device" and not args.get("device_id"):
        raise ToolPolicyError("DEVICE_REQUIRED", "删除设备必须提供 device_id")
    if name == "update_defect_status":
        if not args.get("defect_id") or args.get("status") not in ("OPEN", "HANDLING", "CLOSED"):
            raise ToolPolicyError("INVALID_DEFECT_STATUS", "缺陷状态流转参数不完整或不合法")
    if name == "cancel_ticket" and not args.get("ticket_id"):
        raise ToolPolicyError("TICKET_REQUIRED", "作废票必须提供 ticket_id")
    image_url = str(args.get("image_url") or "")
    if image_url and not (
        image_url.startswith(("/api/upload/", "/api/demo/", "demo://", "http://", "https://", "data:"))
    ):
        raise ToolPolicyError("INVALID_IMAGE_URL", "图片地址不合法")
    if image_url.startswith(("http://", "https://")):
        parsed = urlparse(image_url)
        host = (parsed.hostname or "").lower().rstrip(".")
        allowed = {h.strip().lower().rstrip(".") for h in vision_url_allowlist.split(",") if h.strip()}
        if parsed.username or parsed.password or not host or not any(
                host == domain or host.endswith("." + domain) for domain in allowed):
            raise ToolPolicyError("IMAGE_HOST_FORBIDDEN", "远程图片域名不在视觉工具白名单内")
    if name == "report_defect":
        if not args.get("device_id"):
            raise ToolPolicyError("DEVICE_REQUIRED", "登记缺陷必须关联设备")
        if not args.get("image_url"):
            raise ToolPolicyError("IMAGE_REQUIRED", "登记缺陷必须有现场照片证据")
        if "/api/demo/" in image_url or image_url.startswith("demo://"):
            if not demo_auto_defects:
                raise ToolPolicyError("DEMO_EVIDENCE_FORBIDDEN", "演示图集不能作为生产缺陷证据")
        if args.get("defect_type") not in ("READING_ANOMALY", "RUST", "OIL_LEAK", "SWITCH_MISPLACE"):
            raise ToolPolicyError("INVALID_DEFECT_TYPE", "缺陷类型不合法")
        if args.get("defect_level") not in ("GENERAL", "SERIOUS", "CRITICAL"):
            raise ToolPolicyError("INVALID_DEFECT_LEVEL", "缺陷等级不合法")
    if name == "create_work_order" and (not args.get("defect_id") or not args.get("title")):
        raise ToolPolicyError("DEFECT_REQUIRED", "生成工单必须提供缺陷主键与标题")
