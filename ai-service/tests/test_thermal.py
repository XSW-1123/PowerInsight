"""红外测温热点分析工具测试（合成伪彩图，无外部依赖）。"""
import base64
from typing import Optional

import cv2
import numpy as np

from app.tools import thermal


def _ir_data_url(hot_at=(300, 220), hot_radius=35, temp=255) -> str:
    """生成一张带显著热点的 JET 伪彩红外图，返回 data URL。"""
    base = np.full((480, 640), 80, np.float32)
    base += np.fromfunction(lambda y, x: 20 * np.sin(x / 90) * np.cos(y / 70), base.shape)
    cv2.circle(base, hot_at, hot_radius, temp, -1)
    heat = cv2.GaussianBlur(base, (31, 31), 0)
    norm = cv2.normalize(heat, None, 0, 255, cv2.NORM_MINMAX).astype(np.uint8)
    ir = cv2.applyColorMap(norm, cv2.COLORMAP_JET)
    ok, buf = cv2.imencode(".jpg", ir)
    assert ok
    return "data:image/jpeg;base64," + base64.b64encode(buf).decode()


def test_thermal_locates_hotspot_and_grades():
    r = thermal.analyze_thermal(_ir_data_url())
    assert r["ok"] is True and r["detectType"] == "THERMAL"
    x, y, x2, y2 = r["hotspot"]["bbox"]
    # 热点应落在注入位置附近（伪彩 + 模糊允许少量偏移）
    assert x2 - x < 160 and y2 - y < 160
    assert 230 <= x <= 370 and 150 <= y <= 290
    assert r["relativeDelta"] > 0.42
    assert r["severity"] == "SERIOUS_THERMAL"
    assert "人工复核" in r["description"] or "色标" in r["description"]


def test_thermal_uniform_image_is_normal():
    """温度均匀（无热点）时不应误报。"""
    flat = np.full((480, 640, 3), 120, np.uint8)
    ok, buf = cv2.imencode(".jpg", flat)
    r = thermal.analyze_thermal("data:image/jpeg;base64," + base64.b64encode(buf).decode())
    assert r["ok"] is True
    assert r["severity"] == "NORMAL_THERMAL"


def test_thermal_unreadable_image_reports_failure():
    r = thermal.analyze_thermal("http://127.0.0.1:9/no-such.jpg")
    assert r["ok"] is False


def test_orchestrator_thermal_flow(monkeypatch):
    """规则模式：消息含「红外/测温」时走测温流，不臆造缺陷、不落库。"""
    import app.agent.orchestrator as orch
    from app.schemas import ChatRequest

    monkeypatch.setattr(orch, "analyze_thermal", lambda url: {
        "simulated": False, "detectType": "THERMAL", "ok": True,
        "hotspot": {"bbox": [10, 10, 50, 50], "hotLevel": 0.9, "coldLevel": 0.2},
        "relativeDelta": 0.6, "severity": "SERIOUS_THERMAL",
        "advice": "疑似危急过热：应立即安排停电处理",
        "description": "热点位于 (10,10)~(50,50)。",
    })
    try:
        resp = orch.orchestrator.run(ChatRequest(
            message="分析这张红外测温图 http://img.example.com/ir-01.jpg",
            sessionId="thermal-1"))
        assert "红外测温分析" in resp.answer
        assert "危急" in resp.answer
        assert resp.defectNo is None  # 测温辅助定位不自动落库
        assert any(t.action == "thermal_analyze" for t in resp.trace)
    finally:
        monkeypatch.undo()
