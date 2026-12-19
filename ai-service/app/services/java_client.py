"""Java 业务后端客户端。

Agent 通过本客户端访问「设备台账 / 巡检任务 / 缺陷 / 工单」等业务能力，
这正是「Agent 作为工具调用外部系统」的体现。

错误处理：同时校验 HTTP 状态与业务码 code，任一异常都显式抛出，
避免把后端失败（如 code=500、HTTP 4xx/5xx）静默当作成功。
"""
from typing import Any, Dict, List, Optional

import httpx

from app.config import get_settings

# 复用连接池
_client = httpx.Client(timeout=15)


class JavaApiError(RuntimeError):
    """Java 业务后端调用失败。"""


class JavaApiClient:
    def __init__(self) -> None:
        self.base = get_settings().java_api_base
        # 服务令牌：后端统一鉴权后，Agent 以「系统级 Agent 身份」调用工具接口
        self.headers = {"X-Service-Token": get_settings().service_token}

    def _request(self, method: str, path: str, **kwargs: Any) -> Any:
        from app.agent.actor import current_actor
        actor = current_actor()
        # 浏览器交互一律使用真实用户令牌，Java 后端重新做 RBAC/资质校验；
        # 仅系统级自主巡检等无用户会话的任务使用 Agent 服务令牌。
        if actor.token:
            headers = {"Authorization": f"Bearer {actor.token}"}
        else:
            headers = dict(self.headers)
        headers.update(kwargs.pop("headers", None) or {})
        resp = _client.request(method, f"{self.base}{path}", headers=headers, **kwargs)
        if resp.status_code >= 400:
            raise JavaApiError(f"{path} 返回 HTTP {resp.status_code}")
        body = resp.json()
        code = body.get("code", 0)
        if code != 0:
            raise JavaApiError(f"{path} 业务失败 code={code}: {body.get('message')}")
        return body.get("data")

    def _get(self, path: str, params: Optional[Dict[str, Any]] = None) -> Any:
        return self._request("GET", path, params=params)

    def _post(self, path: str, json_body: Optional[Dict[str, Any]] = None,
              params: Optional[Dict[str, Any]] = None) -> Any:
        return self._request("POST", path, json=json_body, params=params)

    def _put(self, path: str, json_body: Optional[Dict[str, Any]] = None,
             params: Optional[Dict[str, Any]] = None) -> Any:
        return self._request("PUT", path, json=json_body, params=params)

    def _delete(self, path: str) -> Any:
        return self._request("DELETE", path)

    # ---- 工具：设备台账 ----
    def verify_actor(self) -> Dict[str, Any]:
        """用真实用户令牌向 Java 换取身份，不信任 Python 调用方自报角色。"""
        return self._get("/auth/me") or {}

    def query_devices(self, keyword: Optional[str] = None, device_type: Optional[str] = None,
                      room_code: Optional[str] = None, size: int = 50) -> List[Dict[str, Any]]:
        data = self._get("/device/page", {
            "keyword": keyword, "deviceType": device_type,
            "roomCode": room_code, "pageNum": 1, "pageSize": size,
        })
        return (data or {}).get("records", []) if isinstance(data, dict) else []

    def get_device(self, device_id: int) -> Optional[Dict[str, Any]]:
        return self._get(f"/device/{device_id}")

    def list_device_defects(self, device_id: int) -> List[Dict[str, Any]]:
        """设备历史缺陷（走 /device/{id}/profile 履历聚合，供预测性维护建模）。"""
        data = self._get(f"/device/{device_id}/profile")
        return (data or {}).get("defects", []) if isinstance(data, dict) else []

    def get_device_profile(self, device_id: int) -> Dict[str, Any]:
        return self._get(f"/device/{device_id}/profile") or {}

    def create_device(self, device: Dict[str, Any]) -> Dict[str, Any]:
        return self._post("/device", device) or {}

    def update_device(self, device: Dict[str, Any]) -> None:
        self._put("/device", device)

    def delete_device(self, device_id: int) -> None:
        self._delete(f"/device/{device_id}")

    # ---- 工具：缺陷上报 ----
    def report_defect(self, defect: Dict[str, Any]) -> Dict[str, Any]:
        return self._post("/defect/report", defect) or {}

    def list_defects(self, level: Optional[str] = None, status: Optional[str] = None,
                     device_id: Optional[int] = None, size: int = 20) -> Dict[str, Any]:
        return self._get("/defect/page", {
            "defectLevel": level, "status": status, "deviceId": device_id,
            "pageNum": 1, "pageSize": size,
        }) or {}

    def get_defect(self, defect_id: int) -> Dict[str, Any]:
        return self._get(f"/defect/{defect_id}") or {}

    def update_defect_status(self, defect_id: int, status: str) -> None:
        self._put(f"/defect/{defect_id}/status", params={"status": status})

    # ---- 工具：巡检任务 ----
    def list_inspections(self, status: Optional[str] = None, assignee: Optional[str] = None,
                         size: int = 20) -> Dict[str, Any]:
        return self._get("/inspection/page", {
            "status": status, "assignee": assignee, "pageNum": 1, "pageSize": size,
        }) or {}

    # ---- 工具：两票 ----
    def get_ticket(self, ticket_id: int) -> Dict[str, Any]:
        return self._get(f"/ticket/{ticket_id}") or {}

    def list_tickets(self, ticket_type: Optional[str] = None, status: Optional[str] = None,
                     size: int = 20) -> Dict[str, Any]:
        return self._get("/ticket/page", {
            "ticketType": ticket_type, "status": status,
            "pageNum": 1, "pageSize": size,
        }) or {}

    def cancel_ticket(self, ticket_id: int) -> None:
        self._post(f"/ticket/cancel/{ticket_id}")

    # ---- 工具：项目总览 ----
    def dashboard_overview(self) -> Dict[str, Any]:
        return self._get("/dashboard/overview") or {}

    # ---- 工具：工单 ----
    def create_work_order(self, defect_id: Optional[int], device_id: Optional[int],
                          title: str, content: str, assignee: Optional[str],
                          priority: str) -> Dict[str, Any]:
        payload = {
            "defectId": defect_id, "deviceId": device_id, "title": title,
            "content": content, "assignee": assignee, "priority": priority,
        }
        return self._post("/work-order/from-defect", payload) or {}

    def list_repairers(self) -> List[Dict[str, Any]]:
        """维修岗用户列表（Agent 派单用），取代硬编码处理人。"""
        data = self._get("/user/list", {"role": "REPAIRER"})
        return data if isinstance(data, list) else []

    def list_work_orders(self, status: Optional[str] = None,
                         assignee: Optional[str] = None) -> List[Dict[str, Any]]:
        data = self._get("/work-order/page", {
            "status": status, "assignee": assignee, "pageNum": 1, "pageSize": 50,
        })
        return (data or {}).get("records", []) if isinstance(data, dict) else []

    def agent_patrol(self, items: List[Dict[str, Any]], summary: str = "") -> Dict[str, Any]:
        """AI 巡检结果归档：写入真实巡检任务（执行人 = 巡检 Agent），缺陷关联任务。"""
        return self._post("/inspection/agent-patrol",
                          {"summary": summary, "items": items}) or {}

    # ---- 工具：交接班日志 ----
    def shift_log_today(self) -> Dict[str, Any]:
        """本班交接班日志：当日巡视/缺陷/工单/环境联动与遗留事项。"""
        return self._get("/shift-log/today") or {}

    # ---- 工具：两票（工作票/操作票） ----
    def create_ticket(self, payload: Dict[str, Any]) -> Dict[str, Any]:
        """拟票落库（草稿，含后端五防校验结果）。"""
        return self._post("/ticket", payload) or {}

    def check_ticket_steps(self, steps: List[str]) -> List[Dict[str, Any]]:
        """五防预校验：对任意步骤序列即时反馈。"""
        data = self._post("/ticket/check", {"steps": steps})
        return data if isinstance(data, list) else []

    def similar_defects(self, defect_id: int, limit: int = 5) -> List[Dict[str, Any]]:
        """相似历史缺陷与处置经验（辅助消缺决策）。"""
        data = self._get(f"/defect/{defect_id}/similar", {"limit": limit})
        return data if isinstance(data, list) else []

    # ---- 工具：能耗与双碳 ----
    def energy_overview(self) -> Dict[str, Any]:
        """能耗总览：今日/本月电量、峰平谷、碳排、负荷率与节能建议。"""
        return self._get("/energy/overview") or {}

    def energy_alerts(self) -> List[Dict[str, Any]]:
        """主动预警：负载/温度越限、健康度低、缺陷超期未闭环。"""
        data = self._get("/energy/alerts")
        return data if isinstance(data, list) else []


java_client = JavaApiClient()