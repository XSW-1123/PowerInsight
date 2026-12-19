"""生产 Agent 安全边界：权限、证据、审批持久化与单次消费。"""
import pytest

from app.agent import memory as session_memory
from app.agent.actor import Actor, SYSTEM_ACTOR, actor_scope
from app.agent.orchestrator import _AgentSession, orchestrator
from app.agent.policy import ToolPolicyError, allowed_tools, authorize_tool, validate_args
from app.agent.react_agent import ReactLoop, TOOLS_SPEC
from app.agent.task_store import AgentTaskStore
from app.schemas import ApprovalDecisionRequest, ChatRequest, LLMConfig
from app.llm.client import llm_client
from app.services.java_client import java_client


def _actor(username="inspector", role="INSPECTOR"):
    return Actor(user_id=7, username=username, real_name="巡检员", role=role,
                 token="user-token", delegated=True)


def _new_session(store, actor, session_id="production-agent-test"):
    session = _AgentSession()
    session.session_id = session_id
    session.run_id = store.create_run(session_id, actor, "REACT_TOOL_CALLING")
    session.task_status = "RUNNING"
    return session


def _isolate_store(monkeypatch, tmp_path):
    store = AgentTaskStore(str(tmp_path / "agent-test.db"))
    monkeypatch.setattr("app.agent.react_agent.get_task_store", lambda: store)
    monkeypatch.setattr("app.agent.orchestrator.get_task_store", lambda: store)
    return store


def _real_vision(url):
    return {"defectType": "RUST", "confidence": 0.91, "simulated": False,
            "description": "柜体底部锈蚀", "suggestion": "除锈补漆"}


def _defect_args():
    return {"device_id": 1, "defect_type": "RUST", "defect_level": "GENERAL",
            "image_url": "https://obs.example.com/pi/defect/real-1.jpg",
            "description": "柜体底部锈蚀", "suggestion": "除锈补漆"}


def test_repairer_cannot_write_and_model_only_receives_read_tools():
    actor = _actor(role="REPAIRER")
    with pytest.raises(ToolPolicyError) as exc:
        authorize_tool(actor, "report_defect", _defect_args())
    assert exc.value.code == "ROLE_FORBIDDEN"
    names = {t["function"]["name"] for t in allowed_tools(actor, TOOLS_SPEC)}
    assert "query_devices" in names
    assert "report_defect" not in names
    assert "create_work_order" not in names


def test_unknown_tool_fails_closed():
    with pytest.raises(ToolPolicyError) as exc:
        authorize_tool(_actor(), "delete_all_devices", {})
    assert exc.value.code == "UNKNOWN_TOOL"


def test_remote_image_ssrf_targets_and_domain_suffix_spoofing_are_blocked():
    for url in ("http://169.254.169.254/latest/meta-data",
                "http://127.0.0.1:8080/internal",
                "https://obs.example.com.evil.test/photo.jpg",
                "https://user:secret@obs.example.com/photo.jpg"):
        with pytest.raises(ToolPolicyError) as exc:
            validate_args("vision_detect", {"image_url": url}, False, "obs.example.com")
        assert exc.value.code == "IMAGE_HOST_FORBIDDEN"
    validate_args("vision_detect", {
        "image_url": "https://cn-north-4.obs.example.com/photo.jpg"
    }, False, "obs.example.com")


def test_unverified_or_hallucinated_device_cannot_create_approval(monkeypatch, tmp_path):
    """模型即使编造了合法图片证据，也不能为未从台账核验的设备登记缺陷。"""
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor, "unverified-device")
    calls = []
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append(payload))
    args = _defect_args()
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.vision_evidence[args["image_url"]] = _real_vision(args["image_url"])
        result = loop._run_tool("report_defect", args)
    assert result["error"].startswith("DEVICE_NOT_VERIFIED")
    assert session.pending_approval is None
    assert calls == []


def test_write_without_same_image_evidence_never_creates_approval(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor)
    calls = []
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append(payload))
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.known_device_ids.add(1)
        result = loop._run_tool("report_defect", _defect_args())
    assert result["error"].startswith("EVIDENCE_REQUIRED")
    assert session.pending_approval is None
    assert store.get_run(session.run_id)["status"] == "RUNNING"
    assert calls == []


def test_low_confidence_evidence_requires_manual_review(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor)
    loop = ReactLoop(session)
    args = _defect_args()
    loop.known_device_ids.add(int(args["device_id"]))
    loop.vision_evidence[args["image_url"]] = {**_real_vision(args["image_url"]), "confidence": 0.2}
    with actor_scope(actor):
        result = loop._run_tool("report_defect", args)
    assert result["error"].startswith("LOW_CONFIDENCE")
    assert session.pending_approval is None


def test_demo_image_cannot_become_production_defect(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor)
    args = {**_defect_args(), "image_url": "/api/demo/rust-01.jpg"}
    monkeypatch.setattr("app.agent.react_agent.get_settings", lambda: type(
        "TestSettings", (), {"demo_auto_defects": False})())
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.known_device_ids.add(1)
        result = loop._run_tool("report_defect", args)
    assert result["error"].startswith("DEMO_EVIDENCE_FORBIDDEN")
    assert session.pending_approval is None


def test_approval_recovers_after_restart_and_can_only_execute_once(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor)
    calls = []
    monkeypatch.setattr("app.agent.react_agent.detect_defect", _real_vision)
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append(payload) or {
        "id": 101, "defectNo": "DF-REAL-001", **payload})

    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.known_device_ids.add(1)
        loop.device_labels[1] = "1号高压开关柜"
        vision = loop._run_tool("vision_detect", {
            "image_url": _defect_args()["image_url"], "detect_type": "DEFECT"})
        assert vision["defectType"] == "RUST"
        pending = loop._run_tool("report_defect", _defect_args())
    assert pending["approvalRequired"] is True
    assert calls == []
    display = session.pending_approval["display"]
    assert display["action"] == "登记设备缺陷"
    assert display["device"] == "1号高压开关柜"
    assert any(f["label"] == "识别置信度" and f["value"] == "91%" for f in display["fields"])
    approval_id = pending["approvalId"]

    with pytest.raises(PermissionError):
        store.consume_approval(approval_id, _actor(username="another"), approved=True)
    consumed = store.consume_approval(approval_id, actor, approved=True)

    # 新建 Loop/Session 模拟进程重启：证据从 SQLite 轨迹恢复，而非依赖内存。
    resumed = _AgentSession()
    resumed.session_id = session.session_id
    with actor_scope(actor):
        saved = ReactLoop(resumed).execute_approved(consumed)
    assert saved["defectNo"] == "DF-REAL-001"
    assert len(calls) == 1
    assert calls[0]["aiConfidence"] == 0.91
    assert calls[0]["source"] == "AI"
    assert store.get_run(session.run_id)["status"] == "COMPLETED"

    steps = store.list_steps(session.run_id)
    assert [s["step_no"] for s in steps] == [1, 2, 3]
    assert steps[0]["action"] == "vision_detect"  # 审批轨迹不能覆盖原轨迹
    assert steps[-1]["action"] == "report_defect_approved"
    with pytest.raises(RuntimeError):
        store.consume_approval(approval_id, actor, approved=True)
    assert len(calls) == 1


def test_rejected_approval_has_no_side_effect(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor)
    calls = []
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append(payload))
    args = _defect_args()
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.known_device_ids.add(1)
        loop.device_labels[1] = "1号高压开关柜"
        loop.vision_evidence[args["image_url"]] = _real_vision(args["image_url"])
        pending = loop._run_tool("report_defect", args)
    store.consume_approval(pending["approvalId"], actor, approved=False)
    assert store.get_run(session.run_id)["status"] == "CANCELLED"
    assert calls == []


def test_tampered_approved_arguments_are_rejected(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor)
    calls = []
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append(payload))
    args = _defect_args()
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.known_device_ids.add(1)
        loop.device_labels[1] = "1号高压开关柜"
        loop.vision_evidence[args["image_url"]] = _real_vision(args["image_url"])
        pending = loop._run_tool("report_defect", args)
    consumed = store.consume_approval(pending["approvalId"], actor, approved=True)
    consumed["args"]["device_id"] = 999
    with actor_scope(actor):
        result = ReactLoop(session).execute_approved(consumed)
    assert result["error"].startswith("APPROVAL_TAMPERED")
    assert calls == []


def test_work_order_approval_recovers_verified_defect_from_persistent_trace(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor()
    session = _new_session(store, actor, "order-recovery")
    session._record("DefectDetectionAgent", "缺陷已批准登记", "report_defect_approved",
                    {"device_id": 1}, {"id": 101, "defectNo": "DF-REAL-001"})
    calls = []
    monkeypatch.setattr(java_client, "create_work_order", lambda **kwargs: calls.append(kwargs) or {
        "id": 201, "orderNo": "WO-REAL-001"})
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.created_defects.add(101)
        pending = loop._run_tool("create_work_order", {
            "defect_id": 101, "device_id": 1, "title": "锈蚀处理：1号柜",
            "content": "除锈补漆", "priority": "MIDDLE"})
    assert pending["approvalRequired"] is True
    assert calls == []
    consumed = store.consume_approval(pending["approvalId"], actor, approved=True)
    resumed = _AgentSession()
    resumed.session_id = "order-recovery"
    with actor_scope(actor):
        result = ReactLoop(resumed).execute_approved(consumed)
    assert result["orderNo"] == "WO-REAL-001"
    assert calls[0]["defect_id"] == 101


def test_llm_config_http_probe_and_status_never_expose_key(monkeypatch):
    from fastapi.testclient import TestClient
    from main import app
    from app.config import get_settings

    seen = {}

    def fake_probe(config):
        seen["key"] = config.api_key
        return {"ok": True, "model": config.model, "endpointHost": "api.example.com",
                "latencyMs": 12, "message": "连接成功，模型已真实响应"}

    monkeypatch.setattr("app.api.routes.probe_llm_connection", fake_probe)
    client = TestClient(app)
    body = {"config": {"baseUrl": "https://api.example.com/v1", "apiKey": "sk-secret",
                       "model": "model-z"}}
    assert client.post("/v1/agent/llm/test", json=body).status_code == 401
    headers = {"X-Service-Token": get_settings().service_token}
    result = client.post("/v1/agent/llm/test", headers=headers, json=body)
    assert result.status_code == 200
    assert result.json()["ok"] is True
    assert result.json()["model"] == "model-z"
    assert "sk-secret" not in result.text
    assert seen["key"] == "sk-secret"

    status = client.get("/v1/agent/llm/status", headers=headers)
    assert status.status_code == 200
    assert "apiKey" not in status.text
    assert "browserConfigEnabled" in status.json()

    attacked = client.post("/v1/agent/llm/test", headers=headers, json={
        "config": {"baseUrl": "http://169.254.169.254/v1", "model": "x"}})
    assert attacked.status_code == 422


def test_approval_resume_uses_current_browser_model_config(monkeypatch, tmp_path):
    from app.api.routes import approve_agent_action

    store = _isolate_store(monkeypatch, tmp_path)
    monkeypatch.setattr("app.api.routes.get_task_store", lambda: store)
    actor = SYSTEM_ACTOR
    session = _new_session(store, actor, "approval-llm-scope")
    monkeypatch.setattr("app.agent.react_agent.detect_defect", _real_vision)
    monkeypatch.setattr(java_client, "report_defect", lambda payload: {
        "id": 103, "defectNo": "DF-SCOPE-001", **payload})
    with actor_scope(actor):
        loop = ReactLoop(session)
        args = _defect_args()
        loop.known_device_ids.add(1)
        loop.device_labels[1] = "1号高压开关柜"
        loop._run_tool("vision_detect", {"image_url": args["image_url"], "detect_type": "DEFECT"})
        pending = loop._run_tool("report_defect", args)
    store.save_conversation(session.run_id, [
        {"role": "system", "content": "test"},
        {"role": "user", "content": "登记缺陷"},
        {"role": "assistant", "content": None, "tool_calls": [{
            "id": "w1", "type": "function",
            "function": {"name": "report_defect", "arguments": "{}"}}]},
    ])
    observed = {}

    def fake_stream(*args, **kwargs):
        observed["available"] = llm_client.available
        observed["model"] = llm_client._model()
        return {"content": "审批后已继续完成。", "tool_calls": []}

    monkeypatch.setattr(llm_client, "chat_stream", fake_stream)
    config = LLMConfig(baseUrl="https://api.example.com/v1", apiKey="sk-browser",
                       model="browser-model")
    with actor_scope(actor):
        response = approve_agent_action(
            pending["approvalId"], ApprovalDecisionRequest(llmConfig=config), actor)
    assert response["answer"] == "审批后已继续完成。"
    assert observed == {"available": True, "model": "browser-model"}


def test_history_is_bounded_before_reaching_model():
    history = [{"role": "user", "content": "x" * 3000} for _ in range(30)]
    request = ChatRequest(message="查询设备", history=history)
    assert len(request.history) == 12
    assert all(len(item["content"]) == 1200 for item in request.history)


def test_project_wide_tool_matrix_and_approval_contract():
    from app.agent.policy import WRITE_ROLE_RULES
    from app.agent.prompts import REACT_SYSTEM_PROMPT

    names = {t["function"]["name"] for t in TOOLS_SPEC}
    assert len(TOOLS_SPEC) <= 20
    assert {"query_defects", "query_inspections", "query_tickets", "query_dashboard",
            "query_shift_log", "create_device", "update_device", "delete_device",
            "update_defect_status", "cancel_ticket"} <= names
    assert WRITE_ROLE_RULES["create_device"] == frozenset({"ADMIN"})
    assert "INSPECTOR" not in WRITE_ROLE_RULES["delete_device"]
    admin_tools = {t["function"]["name"] for t in allowed_tools(_actor(role="ADMIN"), TOOLS_SPEC)}
    inspector_tools = {t["function"]["name"] for t in allowed_tools(_actor(role="INSPECTOR"), TOOLS_SPEC)}
    assert "create_device" in admin_tools
    assert "create_device" not in inspector_tools
    assert "cancel_ticket" in inspector_tools
    assert "项目里有什么" in REACT_SYSTEM_PROMPT or "统一查询与操作入口" in REACT_SYSTEM_PROMPT


def test_admin_create_device_requires_approval_then_executes_mapped_fields(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor(role="ADMIN")
    session = _new_session(store, actor, "create-device")
    created = []
    monkeypatch.setattr(java_client, "query_devices", lambda keyword=None, **kw: [])
    monkeypatch.setattr(java_client, "create_device", lambda payload: created.append(payload) or {
        "id": 77, **payload})
    args = {"device_code": "TR-02-004", "device_name": "4号干式变压器",
            "device_type": "TRANSFORMER", "status": "RUNNING",
            "health_score": 95, "inspect_cycle_days": 30}
    with actor_scope(actor):
        pending = ReactLoop(session)._run_tool("create_device", args)
    assert pending["approvalRequired"] is True
    assert created == []
    assert session.pending_approval["display"]["action"] == "新增设备台账"
    consumed = store.consume_approval(pending["approvalId"], actor, approved=True)
    with actor_scope(actor):
        result = ReactLoop(session).execute_approved(consumed)
    assert result["id"] == 77
    assert created[0]["deviceCode"] == "TR-02-004"
    assert created[0]["healthScore"] == 95
    assert created[0]["inspectCycleDays"] == 30


def test_delete_device_with_history_is_blocked_before_approval(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor(role="ADMIN")
    session = _new_session(store, actor, "delete-device")
    deleted = []
    monkeypatch.setattr(java_client, "get_device", lambda device_id: {
        "id": device_id, "deviceName": "1号高压开关柜"})
    monkeypatch.setattr(java_client, "get_device_profile", lambda device_id: {
        "device": {"id": device_id}, "defects": [{"id": 1}],
        "workOrders": [], "inspections": []})
    monkeypatch.setattr(java_client, "delete_device", lambda device_id: deleted.append(device_id))
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.known_device_ids.add(1)
        result = loop._run_tool("delete_device", {"device_id": 1})
    assert result["error"].startswith("DEVICE_HAS_HISTORY")
    assert session.pending_approval is None
    assert deleted == []


def test_defect_status_transition_rejects_skip_and_repairer_cannot_close():
    with pytest.raises(ToolPolicyError) as exc:
        authorize_tool(_actor(role="REPAIRER"), "update_defect_status",
                       {"defect_id": 1, "status": "CLOSED"})
    assert exc.value.code == "ROLE_FORBIDDEN"


def test_query_dashboard_returns_real_project_summary(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor(role="INSPECTOR")
    session = _new_session(store, actor, "dashboard")
    monkeypatch.setattr(java_client, "dashboard_overview", lambda: {
        "deviceTotal": 12, "deviceRunning": 10, "defectOpen": 3,
        "orderUnclosed": 2, "inspectionCompletionRate": 87.5, "ignoredNoise": 999})
    with actor_scope(actor):
        result = ReactLoop(session)._run_tool("query_dashboard", {})
    assert result["deviceTotal"] == 12
    assert result["defectOpen"] == 3
    assert "ignoredNoise" not in result


def test_module_queries_return_compact_real_records(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor(role="INSPECTOR")
    session = _new_session(store, actor, "module-queries")
    monkeypatch.setattr(java_client, "list_defects", lambda *a, **kw: {
        "total": 1, "records": [{"id": 9, "defectNo": "DF-1", "status": "OPEN",
                                 "internalNoise": "x"}]})
    monkeypatch.setattr(java_client, "list_inspections", lambda *a, **kw: {
        "total": 1, "records": [{"id": 5, "taskNo": "IT-1", "status": "PENDING"}]})
    monkeypatch.setattr(java_client, "list_tickets", lambda *a, **kw: {
        "total": 1, "records": [{"id": 3, "ticketNo": "TK-1", "status": "DRAFT",
                                 "title": "停电检修"}]})
    with actor_scope(actor):
        loop = ReactLoop(session)
        defects = loop._run_tool("query_defects", {"status": "OPEN"})
        inspections = loop._run_tool("query_inspections", {"status": "PENDING"})
        tickets = loop._run_tool("query_tickets", {"status": "DRAFT"})
    assert defects["defects"][0]["defectNo"] == "DF-1"
    assert "internalNoise" not in defects["defects"][0]
    assert inspections["tasks"][0]["taskNo"] == "IT-1"
    assert tickets["tickets"][0]["ticketNo"] == "TK-1"


def test_cancel_ticket_preflight_blocks_finished_ticket(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor(role="INSPECTOR")
    session = _new_session(store, actor, "cancel-ticket")
    cancelled = []
    monkeypatch.setattr(java_client, "get_ticket", lambda ticket_id: {
        "id": ticket_id, "ticketNo": "TK-9", "status": "FINISHED"})
    monkeypatch.setattr(java_client, "cancel_ticket", lambda ticket_id: cancelled.append(ticket_id))
    with actor_scope(actor):
        result = ReactLoop(session)._run_tool("cancel_ticket", {"ticket_id": 9})
    assert result["error"].startswith("INVALID_TICKET_STATE")
    assert session.pending_approval is None
    assert cancelled == []


def test_admin_update_device_merges_only_business_fields(monkeypatch, tmp_path):
    store = _isolate_store(monkeypatch, tmp_path)
    actor = _actor(role="ADMIN")
    session = _new_session(store, actor, "update-device")
    current = {"id": 1, "deviceCode": "TR-01-001", "deviceName": "1号变压器",
               "deviceType": "TRANSFORMER", "status": "RUNNING", "healthScore": 90,
               "createTime": "2026-01-01T00:00:00", "internalNoise": "do-not-send"}
    updates = []
    monkeypatch.setattr(java_client, "get_device", lambda device_id: dict(current))
    monkeypatch.setattr(java_client, "update_device", lambda payload: updates.append(payload))
    with actor_scope(actor):
        loop = ReactLoop(session)
        loop.known_device_ids.add(1)
        loop.device_labels[1] = "1号变压器"
        pending = loop._run_tool("update_device", {
            "device_id": 1, "location": "一号配电房东侧", "health_score": 88})
    assert pending["approvalRequired"] is True
    assert updates == []
    consumed = store.consume_approval(pending["approvalId"], actor, approved=True)
    with actor_scope(actor):
        result = ReactLoop(session).execute_approved(consumed)
    assert result["ok"] is True
    payload = updates[0]
    assert payload["location"] == "一号配电房东侧"
    assert payload["healthScore"] == 88
    assert payload["deviceCode"] == "TR-01-001"
    assert "createTime" not in payload
    assert "internalNoise" not in payload


def test_react_tool_contract_and_prompt_require_grounded_business_keys():
    from app.agent.prompts import REACT_SYSTEM_PROMPT

    tools = {t["function"]["name"]: t["function"] for t in TOOLS_SPEC}
    assert {"device_id", "image_url"} <= set(tools["report_defect"]["parameters"]["required"])
    assert "defect_id" in tools["create_work_order"]["parameters"]["required"]
    assert "不得根据名称、序号或记忆猜测 ID" in REACT_SYSTEM_PROMPT
    assert "90天" not in REACT_SYSTEM_PROMPT  # 时限只能来自本次检索的现行规程


def test_session_memory_is_isolated_by_delegated_user():
    session_memory.clear("alice:shared")
    session_memory.clear("bob:shared")
    session_memory.update("alice:shared", last_defect={
        "id": 101, "no": "DF-ALICE-001", "type": "RUST", "level": "GENERAL"})
    try:
        with actor_scope(_actor(username="bob")):
            other = orchestrator.run(ChatRequest(sessionId="shared", message="刚才巡检结果怎么样"))
        assert "DF-ALICE-001" not in other.answer
        assert other.sessionId == "bob:shared"
        with actor_scope(_actor(username="alice")):
            owner = orchestrator.run(ChatRequest(sessionId="shared", message="刚才巡检结果怎么样"))
            again = orchestrator.run(ChatRequest(sessionId=owner.sessionId, message="刚才巡检结果怎么样"))
        assert "DF-ALICE-001" in owner.answer
        assert again.sessionId == "alice:shared"  # 不能每轮重复叠加用户前缀
    finally:
        session_memory.clear("alice:shared")
        session_memory.clear("bob:shared")


def test_http_agent_approval_resume_and_replay_protection(monkeypatch, tmp_path):
    """真实 HTTP 链路：未授权拒绝、写前审批、批准后续跑、重复审批 409。"""
    from fastapi.testclient import TestClient
    from main import app
    from app.config import get_settings

    store = _isolate_store(monkeypatch, tmp_path)
    monkeypatch.setattr("app.api.routes.get_task_store", lambda: store)
    monkeypatch.setattr(type(llm_client), "available", property(lambda self: True))
    monkeypatch.setattr("app.agent.react_agent.detect_defect", _real_vision)
    monkeypatch.setattr(java_client, "get_device", lambda device_id: {
        "id": device_id, "deviceName": "1号高压开关柜", "deviceCode": "SW-01-001"})
    calls = []
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append(payload) or {
        "id": 102, "defectNo": "DF-HTTP-001", **payload})
    sequence = iter([
        {"content": "", "tool_calls": [{"id": "v1", "name": "vision_detect", "arguments": {
            "image_url": _defect_args()["image_url"], "detect_type": "DEFECT"}}]},
        {"content": "", "tool_calls": [{"id": "w1", "name": "report_defect", "arguments": _defect_args()}]},
        {"content": "缺陷已登记，后续按规程处理。", "tool_calls": []},
    ])
    monkeypatch.setattr(llm_client, "chat_stream", lambda *a, **k: next(sequence))

    client = TestClient(app)
    payload = {"sessionId": "http-approval", "message": "识别这张照片并登记缺陷",
               "deviceId": 1, "imageUrl": _defect_args()["image_url"]}
    assert client.post("/v1/agent/chat", json=payload).status_code == 401
    headers = {"X-Service-Token": get_settings().service_token}
    response = client.post("/v1/agent/chat", headers=headers, json=payload)
    assert response.status_code == 200
    body = response.json()
    assert body["taskStatus"] == "WAITING_APPROVAL"
    assert body["pendingApproval"]["tool"] == "report_defect"
    assert body["pendingApproval"]["display"]["device"] == "1号高压开关柜"
    assert body["pendingApproval"]["display"]["consequence"]
    assert calls == []

    approval_id = body["pendingApproval"]["id"]
    approved = client.post(f"/v1/agent/approvals/{approval_id}/approve", headers=headers)
    assert approved.status_code == 200
    assert approved.json()["result"]["defectNo"] == "DF-HTTP-001"
    assert approved.json()["answer"] == "缺陷已登记，后续按规程处理。"
    assert approved.json()["taskStatus"] == "COMPLETED"
    assert len(calls) == 1
    replay = client.post(f"/v1/agent/approvals/{approval_id}/approve", headers=headers)
    assert replay.status_code == 409
    assert len(calls) == 1
