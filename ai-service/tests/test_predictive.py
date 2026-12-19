# -*- coding: utf-8 -*-
"""预测性维护模型单测：健康画像的确定性、可解释性与风险分级边界。"""
import datetime as dt

from app.tools.predictive import HEALTH_WARNING, forecast_one, forecast_portraits


def _device(**kw):
    base = {"id": 1, "deviceCode": "TR-01", "deviceName": "1号干式变压器",
            "deviceType": "TRANSFORMER", "roomCode": "A", "status": "RUNNING",
            "healthScore": 92}
    base.update(kw)
    return base


def _defect(level, days_ago, dtype="RUST", no="D-1"):
    return {"defectType": dtype, "defectLevel": level, "defectNo": no,
            "createTime": (dt.datetime.now() - dt.timedelta(days=days_ago)).strftime("%Y-%m-%d %H:%M:%S")}


def test_healthy_device_is_low_risk_and_stable():
    p = forecast_one(_device(), [])
    assert p["riskLevel"] == "LOW"
    assert p["trend"] == "STABLE"
    assert p["healthScore"] >= HEALTH_WARNING
    assert p["projectedDaysToWarning"] is None
    assert p["suggestions"]  # 至少给出例行巡检建议


def test_recent_serious_defects_downgrade_health_and_risk():
    defects = [_defect("SERIOUS", 5, "OIL_LEAK", "D-1"),
               _defect("SERIOUS", 12, "OIL_LEAK", "D-2")]
    p = forecast_one(_device(), defects)
    assert p["healthScore"] < 85  # 健康度被显著拉低（92 → 明显下降）
    assert p["riskLevel"] in ("HIGH", "CRITICAL")
    assert p["trend"] == "DECLINING"
    assert p["defectsRecent30d"] == 2
    assert any("7 日内安排专项检修" in s for s in p["suggestions"])


def test_old_defect_has_less_impact_than_recent():
    recent = forecast_one(_device(), [_defect("SERIOUS", 3)])
    old = forecast_one(_device(), [_defect("SERIOUS", 200)])
    assert recent["healthScore"] < old["healthScore"]  # 时间衰减：近期缺陷冲击更大


def test_projection_window_positive_when_declining():
    defects = [_defect("CRITICAL", 10, "SWITCH_MISPLACE"), _defect("SERIOUS", 20, "RUST")]
    p = forecast_one(_device(), defects)
    if p["declinePerMonth"] > 0 and p["healthScore"] > HEALTH_WARNING:
        assert isinstance(p["projectedDaysToWarning"], int)
        assert p["projectedDaysToWarning"] >= 0


def test_factors_and_confidence_are_explainable():
    defects = [_defect("GENERAL", 40, "RUST", "D-9")]
    p = forecast_one(_device(), defects)
    assert p["factors"] and p["factors"][0]["impact"] > 0
    assert 0 < p["confidence"] <= 0.95


def test_forecast_portraits_summary():
    items = [
        {"device": _device(id=1, deviceName="1号"), "defects": []},
        {"device": _device(id=2, deviceName="2号"),
         "defects": [_defect("CRITICAL", 1, "SWITCH_MISPLACE"), _defect("SERIOUS", 2, "OIL_LEAK")]},
    ]
    result = forecast_portraits(items)
    assert result["total"] == 2
    assert sum(result["byRisk"].values()) == 2
    assert result["needActionCount"] >= 1
    # 需处置设备按紧急度排序，风险高的排在前
    assert result["portraits"][0]["healthScore"] <= result["portraits"][-1]["healthScore"]