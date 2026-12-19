"""标准 MCP（Model Context Protocol）服务端。

使用官方 `mcp` SDK（FastMCP）以 **Streamable HTTP** 传输暴露系统能力，
任何标准 MCP 客户端（Cherry Studio / Cline / Claude Desktop 等）都可直接接入：

    MCP 服务器 URL：http://<host>:8000/v1/mcp   （transport: streamable-http）

本系统因此同时具备双重身份：既是面向用户的 Agent 应用，也是可被其他
智能体编排调用的「工具提供方」（MCP Server）。

依赖说明：`mcp` 包未安装时自动跳过挂载（requirements 已声明），不影响
其余功能与测试；旧 REST 工具接口（/v1/mcp/tools、/v1/mcp/invoke）保留作为
兼容层，供 CI 与轻量客户端使用。
"""
import logging
from typing import Any, Dict, List, Optional

from app.rag.retriever import knowledge_base
from app.services.java_client import java_client

logger = logging.getLogger(__name__)

try:  # 官方 SDK 可选依赖：缺失时降级，仅保留 REST 兼容层
    from mcp.server.fastmcp import FastMCP
except ImportError:  # pragma: no cover - 仅在未安装 mcp 包时触发
    FastMCP = None

mcp_server = FastMCP(
    "power-insight",
    instructions="校园配电房智能运维系统：设备台账 / 电力规程知识库 / 缺陷上报 / 工单闭环",
    stateless_http=True,
    streamable_http_path="/",
) if FastMCP is not None else None


def _register_tools(server: "FastMCP") -> None:
    @server.tool()
    def query_devices(keyword: Optional[str] = None) -> List[Dict[str, Any]]:
        """查询配电房设备台账（名称/编号/类型/位置/状态/健康度）。"""
        devices = java_client.query_devices(keyword=keyword)
        keys = ("id", "deviceName", "deviceCode", "deviceType", "roomCode", "location",
                "status", "healthScore")
        return [{k: d.get(k) for k in keys if d.get(k) is not None} for d in devices]

    @server.tool()
    def kb_search(query: str, top_k: int = 3) -> List[Dict[str, Any]]:
        """检索电力配电房运维规程知识库，返回最相关的规程片段。"""
        return knowledge_base.search(query, top_k=max(1, min(int(top_k), 6)))

    @server.tool()
    def report_defect(device_id: Optional[int], defect_type: str, defect_level: str,
                      description: str, suggestion: str = "",
                      image_url: Optional[str] = None) -> Dict[str, Any]:
        """上报一条缺陷记录（AI 或人工来源），返回缺陷编号。

        defect_type: READING_ANOMALY/RUST/OIL_LEAK/SWITCH_MISPLACE；
        defect_level: GENERAL/SERIOUS/CRITICAL。
        """
        return java_client.report_defect({
            "deviceId": device_id, "defectType": defect_type, "defectLevel": defect_level,
            "description": description, "suggestion": suggestion, "imageUrl": image_url,
        })

    @server.tool()
    def create_work_order(title: str, content: str = "", defect_id: Optional[int] = None,
                          device_id: Optional[int] = None, assignee: Optional[str] = None,
                          priority: str = "MIDDLE") -> Dict[str, Any]:
        """由缺陷生成维修工单并派发处理人，返回工单编号。"""
        return java_client.create_work_order(
            defect_id=defect_id, device_id=device_id, title=title, content=content,
            assignee=assignee, priority=priority)

    @server.tool()
    def list_work_orders(status: Optional[str] = None) -> List[Dict[str, Any]]:
        """查询维修工单列表与状态。"""
        orders = java_client.list_work_orders(status)
        keys = ("id", "orderNo", "title", "status", "priority", "assignee")
        return [{k: o.get(k) for k in keys} for o in orders]

    @server.tool()
    def predict_health(device_id: Optional[int] = None) -> Dict[str, Any]:
        """设备健康画像与预测性维护：劣化趋势 / 风险分级 / 剩余安全窗口 / 维护建议。

        device_id 为空时对全站在册设备批量画像。
        """
        from app.tools.predictive import forecast_one, forecast_portraits
        if device_id:
            device = java_client.get_device(int(device_id)) or {}
            defects = java_client.list_device_defects(int(device_id))
            return forecast_one(device, defects)
        devices = java_client.query_devices(size=50)
        items = [{"device": d, "defects": java_client.list_device_defects(int(d["id"]))}
                 for d in devices]
        return forecast_portraits(items)
    @server.tool()
    def energy_overview() -> Dict[str, Any]:
        """能耗与双碳总览：今日/本月电量、峰平谷结构、碳排放折算、负荷率与节能建议。"""
        return java_client.energy_overview()

    @server.tool()
    def energy_alerts() -> List[Dict[str, Any]]:
        """主动预警列表：负载/温度越限、设备健康度低、缺陷超期未闭环。"""
        return java_client.energy_alerts()


if mcp_server is not None:
    _register_tools(mcp_server)


def mount_mcp(app) -> bool:
    """把 MCP Streamable HTTP 端点挂载到 FastAPI 应用；成功返回 True。"""
    if mcp_server is None:
        logger.warning("未安装 mcp 包，标准 MCP 服务端未启用（REST 兼容层仍可用）")
        return False
    try:
        app.mount("/v1/mcp", mcp_server.streamable_http_app())
        logger.info("标准 MCP 服务端已挂载：/v1/mcp（streamable-http）")
        return True
    except Exception as exc:  # noqa: BLE001
        logger.warning("MCP 服务端挂载失败：%s", exc)
        return False


def session_manager():
    """MCP 会话管理器：必须在主应用 lifespan 中运行（挂载的子应用
    lifespan 不会被 FastAPI 触发，否则请求报 Task group is not initialized）。"""
    return mcp_server.session_manager if mcp_server is not None else None


def health_info() -> Dict[str, Any]:
    return {"standardMcpEnabled": mcp_server is not None, "mcpEndpoint": "/v1/mcp"}
