"""设备健康画像与预测性维护（Predictive Maintenance）。

从「事后发现缺陷」前进一步：基于设备既有健康度、历史缺陷等级与发生时间，
给出**可解释**的劣化趋势与剩余安全运行窗口预估，并生成维护建议——
对应电力运维「从定期检修到预测性维护」的价值跨越。

设计原则：**确定性 + 可解释**。模型不做黑盒猜测，每个扣分与趋势项都可回溯到
具体缺陷记录与时间衰减系数，便于在答辩现场逐条讲清「为什么这样预测」。

与行业标杆（华电智维 / 江苏配网 / 艾默生 Ovation「预测性维护智能体」）的思路一致：
- 以设备健康画像为核心，融合缺陷历史做劣化建模；
- 输出分级风险与处置优先级，支撑「主动预防」而非「被动抢修」。
"""
import datetime as dt
import logging
from typing import Any, Dict, List, Optional

logger = logging.getLogger(__name__)

# 缺陷等级 → 对健康度的基准扣分（越高越严重）
_LEVEL_WEIGHT = {"CRITICAL": 14.0, "SERIOUS": 8.0, "GENERAL": 3.5, "MINOR": 1.5}
_DEFAULT_WEIGHT = 3.0

# 时间衰减：缺陷越久远，对「当前」健康度的即时影响越小
_DECAY_BUCKETS = [(30, 1.0), (90, 0.6), (180, 0.35)]
_DECAY_OLD = 0.15

# 预警线：健康度低于该值即建议安排检修
HEALTH_WARNING = 70
# 观察窗：用于拟合近月劣化速率的默认天数
_TREND_WINDOW_DAYS = 180

# 缺陷类型 → 处置建议（与 labels 中的中文口径保持一致）
_TYPE_SUGGESTION = {
    "RUST": "对锈蚀部位除锈并补做防腐涂层，防止结构强度继续退化",
    "OIL_LEAK": "排查渗漏点并更换密封件，补充绝缘油至正常油位",
    "SWITCH_MISPLACE": "复核开关/刀闸位置与五防逻辑，复位并做传动试验",
    "READING_ANOMALY": "复核实测读数，检查互感器与二次回路，排除三相不平衡",
}


def _parse_time(value: Any) -> Optional[dt.datetime]:
    """宽松解析缺陷时间（兼容 ISO / 空格分隔 / 仅日期）。"""
    if value is None:
        return None
    if isinstance(value, dt.datetime):
        return value
    if isinstance(value, dt.date):
        return dt.datetime(value.year, value.month, value.day)
    text = str(value).strip().replace("T", " ")
    if not text:
        return None
    for fmt in ("%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S", "%Y-%m-%d %H:%M", "%Y-%m-%d"):
        try:
            return dt.datetime.strptime(text, fmt)
        except ValueError:
            continue
    try:
        return dt.datetime.strptime(text[:19], "%Y-%m-%d %H:%M:%S")
    except ValueError:
        return None


def _recency_factor(days: float) -> float:
    for limit, factor in _DECAY_BUCKETS:
        if days <= limit:
            return factor
    return _DECAY_OLD


def _level_weight(level: Optional[str]) -> float:
    return _LEVEL_WEIGHT.get(str(level or "").upper(), _DEFAULT_WEIGHT)


def forecast_one(device: Dict[str, Any], defects: List[Dict[str, Any]],
                 now: Optional[dt.datetime] = None) -> Dict[str, Any]:
    """对单台设备输出健康画像 + 劣化预测 + 维护建议。"""
    now = now or dt.datetime.now()
    base = device.get("healthScore")
    base = float(base) if base is not None else 92.0  # 未录健康度时按健康基线处理

    factors: List[Dict[str, Any]] = []
    weighted_impact = 0.0
    freq_recent = 0
    kinds: List[str] = []

    for d in defects or []:
        weight = _level_weight(d.get("defectLevel"))
        created = _parse_time(d.get("createTime"))
        days = (now - created).total_seconds() / 86400.0 if created else 999.0
        days = max(days, 0.0)
        factor = _recency_factor(days)
        impact = weight * factor
        weighted_impact += impact
        if days <= 30:
            freq_recent += 1
        dtype = str(d.get("defectType") or "").upper()
        if dtype and dtype not in kinds:
            kinds.append(dtype)
        factors.append({
            "defectType": dtype or "GENERAL",
            "defectLevel": str(d.get("defectLevel") or "GENERAL").upper(),
            "daysAgo": round(days, 1),
            "impact": round(impact, 2),
            "note": f"{d.get('defectNo') or ''}".strip() or None,
        })

    # 健康评分：基线减去加权缺陷冲击，夹在 [15, 100]
    score = max(15.0, min(100.0, base - weighted_impact))

    # 劣化速率（健康度点/月）：近窗缺陷冲击折算到月度
    span_months = max(_TREND_WINDOW_DAYS / 30.0, 1.0)
    decline_per_month = weighted_impact / span_months
    if freq_recent >= 2:
        decline_per_month *= 1.25  # 近 30 天多发 → 加速劣化
    elif weighted_impact == 0:
        decline_per_month = 0.0

    if decline_per_month >= 2.0:
        trend = "DECLINING"
    elif decline_per_month > 0.3:
        trend = "SLOW_DECLINE"
    else:
        trend = "STABLE"

    # 剩余窗口：以当前速率外推至预警线所需天数
    if decline_per_month > 0 and score > HEALTH_WARNING:
        projected_days = int((score - HEALTH_WARNING) / decline_per_month * 30)
    elif score <= HEALTH_WARNING:
        projected_days = 0
    else:
        projected_days = None

    # 风险分级
    if score < 60 or (projected_days is not None and projected_days < 30):
        risk = "CRITICAL"
    elif score < HEALTH_WARNING or (projected_days is not None and projected_days < 90):
        risk = "HIGH"
    elif trend in ("DECLINING", "SLOW_DECLINE"):
        risk = "MEDIUM"
    else:
        risk = "LOW"

    suggestions: List[str] = []
    if risk in ("CRITICAL", "HIGH"):
        suggestions.append("建议 7 日内安排专项检修，优先纳入本周检修计划")
    for k in kinds:
        s = _TYPE_SUGGESTION.get(k)
        if s and s not in suggestions:
            suggestions.append(s)
    if not suggestions:
        suggestions.append("状态平稳，按既定巡检周期开展例行巡检即可")

    confidence = round(min(0.95, 0.55 + 0.08 * len(defects)), 2) if defects else 0.6

    return {
        "deviceId": device.get("id"),
        "deviceCode": device.get("deviceCode"),
        "deviceName": device.get("deviceName"),
        "deviceType": device.get("deviceType"),
        "roomCode": device.get("roomCode"),
        "status": device.get("status"),
        "healthScore": int(round(score)),
        "trend": trend,
        "declinePerMonth": round(decline_per_month, 2),
        "projectedDaysToWarning": projected_days,
        "riskLevel": risk,
        "defectCount": len(defects or []),
        "defectsRecent30d": freq_recent,
        "factors": factors[:8],
        "suggestions": suggestions,
        "confidence": confidence,
    }


def forecast_portraits(items: List[Dict[str, Any]],
                       now: Optional[dt.datetime] = None) -> Dict[str, Any]:
    """批量健康画像：items = [{"device": {...}, "defects": [...]}]。"""
    now = now or dt.datetime.now()
    portraits = [forecast_one(it.get("device") or {}, it.get("defects") or [], now) for it in items or []]
    by_risk: Dict[str, int] = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
    for p in portraits:
        by_risk[p["riskLevel"]] = by_risk.get(p["riskLevel"], 0) + 1
    avg_health = round(sum(p["healthScore"] for p in portraits) / len(portraits), 1) if portraits else 0.0
    need_action = [p for p in portraits if p["riskLevel"] in ("CRITICAL", "HIGH")]
    # 需处置设备按「预计窗口升序（越紧急越靠前）」排序，窗口为空视为最宽松
    need_action.sort(key=lambda p: (p["projectedDaysToWarning"] is None,
                                    p["projectedDaysToWarning"] or 10 ** 6))
    return {
        "generatedAt": now,
        "total": len(portraits),
        "avgHealthScore": avg_health,
        "byRisk": by_risk,
        "needActionCount": len(need_action),
        "portraits": sorted(portraits, key=lambda p: p["healthScore"]),
    }