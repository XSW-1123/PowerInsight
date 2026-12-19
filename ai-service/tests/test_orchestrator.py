"""多 Agent 编排测试。

说明：这些测试不依赖大模型（未配置时自动降级为规则模式），
Java 后端不可用时也会优雅降级，因此在 CI 中可稳定运行。
"""
import concurrent.futures as cf

from app.agent.orchestrator import orchestrator, _augment
from app.schemas import ChatRequest
from app.services.java_client import java_client
from app.tools.vision import detect_defect, read_meter


def test_kb_query_flow_uses_diagnosis_agent():
    resp = orchestrator.run(ChatRequest(message="接地刀闸位置异常应该怎么处理？"))
    assert resp.answer
    assert "DiagnosisAgent" in resp.agentsInvolved
    assert "PlannerAgent" in resp.agentsInvolved
    assert len(resp.trace) >= 2
    assert resp.mode in ("rule", "llm")


def test_kb_query_is_not_misclassified_as_inspect():
    """含「怎么处理」的咨询应判定为知识库查询，而不是巡检并落库缺陷。"""
    resp = orchestrator.run(ChatRequest(message="接地刀闸位置异常应该怎么处理？"))
    assert "DefectDetectionAgent" not in resp.agentsInvolved
    assert resp.defectNo is None


def test_inspection_flow_produces_conclusion():
    resp = orchestrator.run(ChatRequest(message="帮我巡检一下 1 号设备", deviceId=1))
    assert resp.answer
    assert "DefectDetectionAgent" in resp.agentsInvolved


def test_normal_inspection_reports_no_defect():
    """演示模式下对无缺陷线索的巡检不应臆造缺陷。"""
    resp = orchestrator.run(ChatRequest(message="帮我巡检一下 1 号设备", deviceId=1))
    assert "未发现明显缺陷" in resp.answer
    assert resp.defectNo is None


def test_detect_defect_returns_structured_result():
    result = detect_defect("https://obs.example.com/pi/defect/rust-demo.jpg")
    assert result["detectType"] == "DEFECT"
    assert 0 <= result.get("confidence", -1) <= 1


def test_detect_defect_without_hint_is_normal():
    result = detect_defect("demo://defect/inspect-1.jpg")
    assert result["defectType"] == "NORMAL"


def test_read_meter_returns_reading():
    result = read_meter("https://obs.example.com/pi/meter/reading-380.jpg")
    assert result["detectType"] == "METER"
    assert "reading" in result


def test_multi_turn_context_augments_short_followup():
    """多轮：短追问应结合上一轮用户问题理解意图（否则会落到默认意图）。"""
    history = [
        {"role": "user", "content": "查询当前工单情况"},
        {"role": "assistant", "content": "当前工单情况：1 条处理中"}
    ]
    resp = orchestrator.run(ChatRequest(message="那还有吗？", history=history))
    assert "WorkOrderAgent" in resp.agentsInvolved


def test_strong_intent_wins_on_raw_message():
    """多轮：上一轮是知识库咨询，本轮直接查工单时不能被拼接文本带偏。"""
    history = [
        {"role": "user", "content": "接地刀闸位置异常应该怎么处理？"},
        {"role": "assistant", "content": "根据配电房运维规程……"}
    ]
    resp = orchestrator.run(ChatRequest(message="查询当前工单情况", history=history))
    assert "WorkOrderAgent" in resp.agentsInvolved
    assert "DiagnosisAgent" not in resp.agentsInvolved


def test_concurrent_runs_are_isolated():
    """并发请求的编排状态必须互不串扰（回归此前的单例共享状态缺陷）。"""
    cases = [
        ("查询设备台账", "InspectionSchedulerAgent", "WorkOrderAgent"),
        ("查询当前工单情况", "WorkOrderAgent", "InspectionSchedulerAgent"),
    ] * 8

    def one(item):
        msg, expect, forbidden = item
        resp = orchestrator.run(ChatRequest(message=msg))
        return expect in resp.agentsInvolved and forbidden not in resp.agentsInvolved

    with cf.ThreadPoolExecutor(max_workers=8) as ex:
        results = list(ex.map(one, cases))
    assert all(results)


def test_answer_uses_chinese_enums():
    """Agent 回答不应直接暴露英文枚举（工单/设备状态、缺陷类型）。"""
    resp = orchestrator.run(ChatRequest(message="查询当前工单情况"))
    assert "[HANDLING]" not in resp.answer and "[CREATED]" not in resp.answer


def test_workorder_title_uses_chinese_defect_type():
    """自动开单的标题应使用中文缺陷类型，而不是 SWITCH_MISPLACE 这类英文枚举。"""
    resp = orchestrator.run(
        ChatRequest(message="识别照片 https://obs.example.com/pi/defect/switch-demo.jpg"))
    if resp.workOrderNo is not None:
        assert "SWITCH_MISPLACE" not in (resp.answer or "")


def test_blank_message_rejected():
    """空白消息应被 Pydantic 拒绝（此前返回 200 且走默认意图）。"""
    import pytest
    from pydantic import ValidationError
    with pytest.raises(ValidationError):
        ChatRequest(message="   ")


DEMO_DEVICES = [
    {"id": 1, "deviceName": "1号干式变压器", "deviceCode": "TR-01-001", "status": "RUNNING", "healthScore": 95},
    {"id": 2, "deviceName": "2号干式变压器", "deviceCode": "TR-01-002", "status": "RUNNING", "healthScore": 94},
    {"id": 3, "deviceName": "1号高压开关柜", "deviceCode": "SW-01-001", "status": "RUNNING", "healthScore": 96},
]


def _with_devices(monkeypatch, devices):
    """替换 java_client 单例的台账查询（编排器持有的是实例引用）。"""
    from app.services.java_client import java_client
    monkeypatch.setattr(java_client, "query_devices", lambda *a, **k: devices)
    monkeypatch.setattr(java_client, "agent_patrol", lambda items, summary="": {"archived": len(items)})


def test_device_match_ignores_spaces(monkeypatch):
    """「巡检 1 号干式变压器」与台账「1号干式变压器」应命中同一设备。"""
    from app.agent.orchestrator import _resolve_device
    _with_devices(monkeypatch, DEMO_DEVICES)
    dev = _resolve_device("巡检 1 号干式变压器", None)
    assert dev is not None
    assert dev["deviceName"] == "1号干式变压器"


def test_device_ordinal_prefers_named_device(monkeypatch):
    """「N号」优先匹配名称含「N号」的设备，而非按列表顺序盲取。"""
    from app.agent.orchestrator import _resolve_device
    # 列表顺序与名称序号故意错开：第一台是 2号，第二台才是 1号
    _with_devices(monkeypatch, [DEMO_DEVICES[1], DEMO_DEVICES[0], DEMO_DEVICES[2]])
    dev = _resolve_device("巡检1号干式变压器", None)
    assert dev["deviceName"] == "1号干式变压器"


def test_device_ordinal_fallback_to_position(monkeypatch):
    """名称都不含「N号」时才退回列表序号。"""
    from app.agent.orchestrator import _resolve_device
    devices = [{"id": 9, "deviceName": "进线柜", "deviceCode": "CB-09", "status": "RUNNING"},
               {"id": 10, "deviceName": "直流屏", "deviceCode": "CB-10", "status": "RUNNING"}]
    _with_devices(monkeypatch, devices)
    assert _resolve_device("看看2号", None)["deviceName"] == "直流屏"
    assert _resolve_device("看看99号", None) is None

def test_full_inspection_produces_report(monkeypatch):
    """全站自主巡检：应拆解多步任务链并生成《全站巡检报告》。"""
    _with_devices(monkeypatch, DEMO_DEVICES)
    resp = orchestrator.run(ChatRequest(message="巡检全部设备"))
    assert "全站巡检报告" in resp.answer
    assert "InspectionSchedulerAgent" in resp.agentsInvolved
    assert "PlannerAgent" in resp.agentsInvolved
    # 每台设备一条巡检轨迹
    assert len(resp.trace) >= 3


def test_full_inspection_not_misrouted_by_keyword_overlap(monkeypatch):
    """「巡检全部设备」不应被工单/规程等强关键词抢走。"""
    _with_devices(monkeypatch, DEMO_DEVICES)
    resp = orchestrator.run(ChatRequest(message="帮我把所有设备巡检一遍"))
    assert "全站巡检报告" in resp.answer

def test_greeting_does_not_inherit_inspection_context(monkeypatch):
    """回归：上一轮巡检后说“你好”，不得再次巡检/落缺陷/开工单。"""
    calls = []
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append("defect") or {})
    monkeypatch.setattr(java_client, "create_work_order", lambda **kw: calls.append("order") or {})
    history = [
        {"role": "user", "content": "巡检 2号高压开关柜"},
        {"role": "assistant", "content": "发现开关错位，已登记 DF-1，工单 WO-1"},
    ]
    resp = orchestrator.run(ChatRequest(message="你好", sessionId="greet-1", history=history))
    assert calls == []
    assert resp.defectNo is None and resp.workOrderNo is None
    assert "DefectDetectionAgent" not in resp.agentsInvolved
    assert "你好" in resp.answer


def test_unknown_input_has_no_business_side_effect(monkeypatch):
    """无法判断意图时应拒绝猜测执行，而不是默认巡检。"""
    calls = []
    monkeypatch.setattr(java_client, "report_defect", lambda payload: calls.append("defect") or {})
    monkeypatch.setattr(java_client, "create_work_order", lambda **kw: calls.append("order") or {})
    resp = orchestrator.run(ChatRequest(message="今天天气怎么样", sessionId="unknown-1"))
    assert calls == []
    assert resp.defectNo is None
    assert "不能确定" in resp.answer or "不会" in resp.answer


def test_augment_only_for_explicit_followup():
    history = [{"role": "user", "content": "巡检 2号高压开关柜"}]
    assert _augment("你好", history) == "你好"
    assert _augment("那还有吗", history).startswith("巡检")

def test_unapproved_defect_never_creates_defect_or_orphan_order(monkeypatch):
    """真实照片识别后先等待审批；批准前绝不写缺陷，更不会产生孤立工单。"""
    device = {"id": 1, "deviceName": "1号高压开关柜", "deviceCode": "SW-01-001", "status": "RUNNING"}
    calls = []
    monkeypatch.setattr(java_client, "get_device", lambda device_id: device)
    def fail(payload):
        raise RuntimeError("backend rejected")
    monkeypatch.setattr(java_client, "report_defect", fail)
    monkeypatch.setattr(java_client, "create_work_order", lambda **kw: calls.append(kw) or {"orderNo": "WO-BAD"})
    resp = orchestrator.run(ChatRequest(message="识别照片 https://obs.example.com/pi/defect/switch-demo.jpg", deviceId=1))
    assert calls == []
    assert resp.workOrderNo is None
    assert resp.taskStatus == "WAITING_APPROVAL"
    assert resp.pendingApproval["tool"] == "report_defect"
    assert "确认后才会写入" in resp.answer
