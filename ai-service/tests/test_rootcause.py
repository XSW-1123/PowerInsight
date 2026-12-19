# -*- coding: utf-8 -*-
"""根因分析（因果故障树）单测。"""
from app.tools.rootcause import analyze_rootcause, format_rootcause


def test_known_defect_has_structured_causes():
    r = analyze_rootcause("OIL_LEAK", "SERIOUS", device_name="1号油浸变压器")
    assert r["defectType"] == "OIL_LEAK"
    assert r["rootCauses"] and len(r["rootCauses"]) >= 2
    first = r["rootCauses"][0]
    assert first["likelihood"] == "高"  # 按可能性排序
    assert all(k in first for k in ("cause", "evidence", "action", "permanent"))


def test_unknown_type_falls_back_to_general():
    r = analyze_rootcause("UNKNOWN_TYPE")
    assert r["defectType"] == "GENERAL"
    assert r["rootCauses"]


def test_severity_note_matches_level():
    assert "紧急" in analyze_rootcause("RUST", "CRITICAL")["severityNote"]
    assert "一般" in analyze_rootcause("RUST", "GENERAL")["severityNote"]


def test_format_rootcause_is_readable():
    text = format_rootcause(analyze_rootcause("SWITCH_MISPLACE", "SERIOUS", device_name="1号高压开关柜"))
    assert "根因分析" in text
    assert "根治" in text
    assert "因果故障树" in text