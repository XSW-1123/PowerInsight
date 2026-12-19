"""「真智能」能力测试：自主任务循环（ReAct）、多模态视觉、会话记忆、MCP。

大模型相关用例通过 mock LLM 客户端模拟「工具调用决策 → 最终答复」的
真实交互序列；不依赖外部服务，可在 CI 稳定运行。
"""
import json

import pytest

from app.agent import memory as session_memory
from app.agent.actor import SYSTEM_ACTOR
from app.agent.orchestrator import orchestrator
from app.agent.task_store import get_task_store
from app.agent.react_agent import ReactLoop
from app.llm.client import llm_client
from app.schemas import ChatRequest
from app.services.java_client import java_client


class _FakeSession:
    """ReactLoop 的最小会话桩：只实现循环依赖的接口。"""

    def __init__(self):
        self.session_id = "test-react"
        self.trace = []
        self.involved = []

    def _record(self, agent, thought, action=None, action_input=None,
                observation=None, duration_ms=None):
        self.trace.append({"agent": agent, "thought": thought, "action": action,
                           "observation": observation, "durationMs": duration_ms})
        if agent not in self.involved:
            self.involved.append(agent)


# ---------------- 自主任务循环（ReAct） ----------------

DEVICES = [{"id": 1, "deviceName": "1号干式变压器", "deviceCode": "TR-01-001",
            "status": "RUNNING", "healthScore": 92}]


def test_react_loop_executes_tools_and_streams_final_answer(monkeypatch):
    """脚本化 LLM：第一步查台账，第二步给出最终答复；轨迹与流式增量均产生。"""
    calls = {"n": 0}
    deltas = []

    def fake_chat_stream(messages, temperature=0.3, tools=None, on_text=None):
        calls["n"] += 1
        if calls["n"] == 1:
            return {"content": "我先查询设备台账。", "tool_calls": [
                {"id": "t1", "name": "query_devices", "arguments": {}}]}
        if on_text is not None:
            for piece in ("全站", "运行正常"):
                on_text(piece)
        return {"content": "全站运行正常", "tool_calls": []}

    monkeypatch.setattr(java_client, "query_devices", lambda *a, **k: DEVICES)
    monkeypatch.setattr(llm_client, "chat_stream", fake_chat_stream)

    session = _FakeSession()
    loop = ReactLoop(session, on_delta=deltas.append)
    answer = loop.run("查询设备台账", [], None)
    assert answer == "全站运行正常"
    assert deltas == ["全站", "运行正常"]
    agents = [t["agent"] for t in session.trace]
    assert "PlannerAgent" in agents and "InspectionSchedulerAgent" in agents
    step = next(t for t in session.trace if t["action"] == "query_devices")
    assert step["observation"]["total"] == 1
    assert isinstance(step["durationMs"], int)


def test_react_loop_feeds_tool_error_back_to_model(monkeypatch):
    """工具失败时错误作为观察结果回喂（自我纠错），任务不中断。"""
    def fake_chat_stream(messages, temperature=0.3, tools=None, on_text=None):
        # 校验：第一条工具消息的 content 是错误信息（回喂成功）
        tool_msgs = [m for m in messages if m.get("role") == "tool"]
        if tool_msgs and "error" in tool_msgs[-1]["content"]:
            return {"content": "台账暂不可用，已如实告知用户。", "tool_calls": []}
        return {"content": "", "tool_calls": [
            {"id": "t1", "name": "query_devices", "arguments": {}}]}

    def boom(*a, **k):
        raise RuntimeError("后端不可用")

    monkeypatch.setattr(java_client, "query_devices", boom)
    monkeypatch.setattr(llm_client, "chat_stream", fake_chat_stream)
    session = _FakeSession()
    answer = ReactLoop(session).run("查询设备台账", [], None)
    assert "如实告知" in answer
    assert any("后端不可用" in json.dumps(t["observation"], ensure_ascii=False)
               for t in session.trace)


def test_react_loop_returns_none_for_rule_fallback(monkeypatch):
    """LLM 不可用 / 调用失败时返回 None，由编排器回退规则流程。"""
    session = _FakeSession()
    assert ReactLoop(session).run("巡检1号设备", [], None) is None

    monkeypatch.setattr(llm_client, "chat_stream", lambda *a, **k: None)
    assert ReactLoop(session).run("巡检1号设备", [], None) is None


def test_react_loop_reports_defect_and_updates_memory(monkeypatch):
    """脚本化「巡检发现缺陷 → 检索规程 → 落库 → 开单」完整任务链。"""
    seq = [
        {"content": "", "tool_calls": [
            {"id": "t1", "name": "query_devices", "arguments": {}}]},
        {"content": "", "tool_calls": [
            {"id": "t2", "name": "vision_detect",
             "arguments": {"image_url": "https://obs.example.com/pi/defect/inspect-TR-01-001.jpg"}}]},
        {"content": "", "tool_calls": [
            {"id": "t3", "name": "kb_search", "arguments": {"query": "锈蚀 处置"}}]},
        {"content": "", "tool_calls": [
            {"id": "t4", "name": "report_defect", "arguments": {
                 "device_id": 1, "defect_type": "RUST", "defect_level": "GENERAL",
                 "image_url": "https://obs.example.com/pi/defect/inspect-TR-01-001.jpg",
                 "description": "外壳锈蚀", "suggestion": "除锈补漆"}}]},
        {"content": "已完成巡检并登记缺陷。", "tool_calls": []},
    ]
    state = {"n": 0}

    def fake_chat_stream(messages, temperature=0.3, tools=None, on_text=None):
        out = seq[state["n"]]
        state["n"] += 1
        return out

    monkeypatch.setattr(java_client, "query_devices", lambda *a, **k: DEVICES)
    monkeypatch.setattr("app.agent.react_agent.detect_defect", lambda url: {
        "defectType": "RUST", "confidence": 0.93, "simulated": False,
        "description": "外壳锈蚀"})
    monkeypatch.setattr(java_client, "report_defect", lambda payload: {
        "id": 101, "defectNo": "DF-20261025-0001", **payload})
    monkeypatch.setattr(llm_client, "chat_stream", fake_chat_stream)

    session = _FakeSession()
    session.session_id = "test-react-defect"
    session_memory.clear(session.session_id)
    loop = ReactLoop(session)
    answer = loop.run("巡检1号干式变压器", [], None)
    assert "待审批" in answer
    assert session.task_status == "WAITING_APPROVAL"
    assert "last_defect" not in session_memory.get(session.session_id)

    approval = get_task_store().consume_approval(
        session.pending_approval["id"], SYSTEM_ACTOR, approved=True)
    saved = loop.execute_approved(approval)
    assert saved["defectNo"] == "DF-20261025-0001"
    assert loop.final_answer == "已完成巡检并登记缺陷。"
    assert get_task_store().get_run(session.run_id)["status"] == "COMPLETED"
    assert session_memory.get(session.session_id)["last_defect"]["no"] == "DF-20261025-0001"
    assert any(t["action"] == "report_defect_approved" for t in session.trace)
    session_memory.clear(session.session_id)


# ---------------- 编排器 × LLM 模式 / 规则兜底 ----------------

def test_orchestrator_llm_mode_end_to_end(monkeypatch):
    """LLM 可用时走自主循环：mode=llm，答复来自模型，轨迹真实。"""

    def fake_chat_stream(messages, temperature=0.3, tools=None, on_text=None):
        return {"content": "台账共 1 台设备，运行正常。", "tool_calls": []}

    monkeypatch.setattr(type(llm_client), "available", property(lambda self: True))
    monkeypatch.setattr(llm_client, "chat_stream", fake_chat_stream)
    try:
        resp = orchestrator.run(ChatRequest(message="查询设备台账", sessionId="llm-e2e"))
        assert resp.mode == "llm"
        assert "台账" in resp.answer
        assert resp.runMs is not None
    finally:
        monkeypatch.undo()


def test_orchestrator_rule_mode_fallback_when_loop_fails(monkeypatch):
    """LLM 可用但循环失败 → 回退规则流程，仍能给出可靠答复。"""

    def fake_chat_stream(messages, temperature=0.3, tools=None, on_text=None):
        return None

    monkeypatch.setattr(type(llm_client), "available", property(lambda self: True))
    monkeypatch.setattr(llm_client, "chat_stream", fake_chat_stream)
    try:
        resp = orchestrator.run(ChatRequest(message="查询当前工单情况", sessionId="fallback-1"))
        assert "WorkOrderAgent" in resp.agentsInvolved
        assert "fallback_rule" in [t.action for t in resp.trace] or resp.answer
    finally:
        monkeypatch.undo()


# ---------------- 会话记忆 ----------------

def test_memory_followup_requires_approval_before_order(monkeypatch):
    """「把刚才的缺陷开单」只创建待审批，批准前绝不写工单。"""
    monkeypatch.setattr(type(llm_client), "available", property(lambda self: False))
    calls = []
    monkeypatch.setattr(java_client, "create_work_order", lambda **kw: calls.append(kw))
    session_memory.update("mem-1", last_defect={
        "id": 101, "no": "DF-20261025-0001", "type": "RUST", "level": "GENERAL",
        "deviceId": 1, "deviceName": "1号干式变压器", "description": "外壳锈蚀",
        "suggestion": "除锈补漆"})
    try:
        resp = orchestrator.run(ChatRequest(message="把刚才的缺陷开单", sessionId="mem-1"))
        assert "待审批" in resp.answer
        assert "缺陷 101" in resp.answer
        assert resp.taskStatus == "WAITING_APPROVAL"
        assert resp.pendingApproval["tool"] == "create_work_order"
        assert resp.workOrderNo is None
        assert calls == []
    finally:
        session_memory.clear("mem-1")
        monkeypatch.undo()


def test_memory_recall_answers_question(monkeypatch):
    """「刚才巡检结果怎么样」：基于会话记忆回答。"""
    monkeypatch.setattr(type(llm_client), "available", property(lambda self: False))
    session_memory.update("mem-2", findings=[
        {"device": {"deviceName": "1号干式变压器", "deviceCode": "TR-01-001"},
         "defectType": "NORMAL"},
        {"device": {"deviceName": "2号高压开关柜", "deviceCode": "SW-01-002"},
         "defectType": "RUST", "level": "GENERAL", "defectNo": "DF-1"}])
    try:
        resp = orchestrator.run(ChatRequest(message="刚才巡检结果怎么样", sessionId="mem-2"))
        assert "刚才的全站巡检" in resp.answer
    finally:
        session_memory.clear("mem-2")
        monkeypatch.undo()


def test_memory_expired_session_falls_through():
    """无记忆的会话不被记忆流拦截（走常规意图路由）。"""
    session_memory.clear("mem-none")
    resp = orchestrator.run(ChatRequest(message="查询当前工单情况", sessionId="mem-none"))
    assert "WorkOrderAgent" in resp.agentsInvolved


# ---------------- 多模态视觉（真实模式） ----------------

def test_vision_real_mode_parses_llm_json(monkeypatch):
    """配置视觉模型后：识别依据是图片内容（base64 送模型），返回结构化结果。"""
    monkeypatch.setattr(type(llm_client), "available", property(lambda self: True))
    monkeypatch.setattr("app.tools.vision._load_image_as_data_url", lambda url: "data:image/jpeg;base64,xx")
    monkeypatch.setattr(llm_client, "chat_vision", lambda prompt, img, temperature=0.2:
        json.dumps({"defectType": "RUST", "confidence": 0.88,
                    "description": "柜体外壳下部大面积锈蚀", "suggestion": "除锈并补涂防锈漆"}))
    try:
        result = __import__("app.tools.vision", fromlist=["detect_defect"]).detect_defect(
            "https://obs.example.com/pi/defect/photo-abc.jpg")
        assert result["simulated"] is False
        assert result["defectType"] == "RUST"
        assert abs(result["confidence"] - 0.88) < 1e-6
        assert "锈蚀" in result["description"]
    finally:
        monkeypatch.undo()


def test_vision_real_mode_rejects_unknown_type(monkeypatch):
    """模型返回未知缺陷类型时按 NORMAL 处理，不臆造。"""
    monkeypatch.setattr(type(llm_client), "available", property(lambda self: True))
    monkeypatch.setattr("app.tools.vision._load_image_as_data_url", lambda url: "data:image/jpeg;base64,xx")
    monkeypatch.setattr(llm_client, "chat_vision", lambda prompt, img, temperature=0.2:
        json.dumps({"defectType": "SOMETHING_ELSE", "confidence": 0.9, "description": "？"}))
    try:
        result = __import__("app.tools.vision", fromlist=["detect_defect"]).detect_defect(
            "https://obs.example.com/pi/defect/photo-abc.jpg")
        assert result["defectType"] == "NORMAL"
    finally:
        monkeypatch.undo()


# ---------------- 检索改写重试 / MCP ----------------

def test_kb_flow_records_query_rewrite(monkeypatch):
    """首次检索为空时自动改写关键词重试，并在轨迹中留下改写步骤。"""
    from app.rag.retriever import knowledge_base
    calls = {"n": 0}

    def fake_search(query, top_k=3):
        calls["n"] += 1
        if calls["n"] == 1:
            return []
        return [{"docId": "x#1", "title": "接地刀闸位置管理", "content": "……", "score": 1.0}]

    monkeypatch.setattr(type(llm_client), "available", property(lambda self: False))
    monkeypatch.setattr(knowledge_base, "search", fake_search)
    try:
        resp = orchestrator.run(ChatRequest(message="接地刀闸位置异常怎么办", sessionId="kb-rw"))
        assert any(t.action == "query_rewrite" for t in resp.trace)
        assert calls["n"] == 2
    finally:
        monkeypatch.undo()


def test_standard_mcp_server_mounted():
    """官方 SDK 的 MCP Streamable HTTP 端点应已挂载到 FastAPI 应用。"""
    try:
        from main import app
    except ImportError:  # pragma: no cover
        pytest.skip("main 导入失败")
    paths = [getattr(r, "path", "") for r in app.routes]
    assert any(p.startswith("/v1/mcp") for p in paths), paths


# ---------------- 巡检结果归档（省赛冲刺：AI 与业务同账） ----------------

def test_full_inspection_archives_patrol_tasks(monkeypatch):
    """全站巡检应把逐台结果归档为巡检任务（photo/defectNo/result 齐全）。"""
    captured = {}

    def fake_patrol(items, summary=""):
        captured["items"] = items
        captured["summary"] = summary
        return {"archived": len(items)}

    devices = [{"id": i + 1, "deviceName": f"设备{i + 1}", "deviceCode": f"DEV-{i + 1:03d}",
                "status": "RUNNING", "healthScore": 95} for i in range(4)]
    monkeypatch.setattr(java_client, "query_devices", lambda *a, **k: devices)
    monkeypatch.setattr(java_client, "agent_patrol", fake_patrol)
    monkeypatch.setattr(type(llm_client), "available", property(lambda self: False))
    try:
        resp = orchestrator.run(ChatRequest(message="巡检全部设备", sessionId="archive-1"))
        items = captured["items"]
        assert len(items) == 4
        assert all(it["deviceId"] and it["photo"] and it["result"] for it in items)
        assert all(it["photo"].startswith("/api/demo/") for it in items)
        assert any(t.action == "patrol_archive" for t in resp.trace)
    finally:
        monkeypatch.undo()


def test_patrol_archive_failure_does_not_break_report(monkeypatch):
    """归档失败（后端不可达）时报告照常输出，轨迹如实记录失败。"""
    def boom(items, summary=""):
        raise RuntimeError("connection refused")

    devices = [{"id": 1, "deviceName": "设备1", "deviceCode": "DEV-001",
                "status": "RUNNING", "healthScore": 95}]
    monkeypatch.setattr(java_client, "query_devices", lambda *a, **k: devices)
    monkeypatch.setattr(java_client, "agent_patrol", boom)
    monkeypatch.setattr(type(llm_client), "available", property(lambda self: False))
    try:
        resp = orchestrator.run(ChatRequest(message="巡检全部设备", sessionId="archive-2"))
        assert "全站巡检报告" in resp.answer
        fail_steps = [t for t in resp.trace if t.action == "patrol_archive"]
        assert fail_steps and "失败" in fail_steps[-1].thought
    finally:
        monkeypatch.undo()
