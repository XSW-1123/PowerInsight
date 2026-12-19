"""设备缺陷根因分析（Root-Cause Analysis）。

从「发现了什么缺陷」前进一步到「为什么会发生、如何根治」——
以可解释的因果故障树回答根因：每类缺陷给出按可能性排序的根因链、
现场取证要点、临时处置与根治措施，对应电力运维「根因定位/故障树分析」实践。

设计原则：**确定性 + 可解释**（与 predictive 一致），不做黑盒猜测，
每条根因都可追溯到「机理 + 取证 + 处置」，便于答辩现场讲清因果逻辑。
"""
from typing import Any, Dict, List, Optional

logger_name = __name__

# 缺陷类型 → 故障树（按可能性排序的根因链）。每条含：机理 / 可能性 / 现场取证 / 处置 / 根治。
_FAULT_TREE: Dict[str, List[Dict[str, str]]] = {
    "RUST": [
        {"cause": "环境潮湿、通风不良导致柜体/母排表面凝露，引发电化学锈蚀",
         "likelihood": "高", "evidence": "测量配电房温湿度；查看锈蚀是否集中在通风死角",
         "action": "对锈蚀部位打磨除锈并补涂防锈漆", "permanent": "加装除湿机/改善通风，纳入重点巡检"},
        {"cause": "防腐涂层老化失效，失去隔离防护", "likelihood": "中",
         "evidence": "观察涂层是否大面积起皮脱落", "action": "局部除锈补漆",
         "permanent": "评估整体重做防腐涂装，缩短涂层复检周期"},
    ],
    "OIL_LEAK": [
        {"cause": "密封件（垫圈/油封）老化硬化，密封失效渗漏", "likelihood": "高",
         "evidence": "查看渗漏点是否位于法兰/密封面，擦拭后是否复渗", "action": "更换密封件并紧固",
         "permanent": "更换为耐油耐高温密封件，记录更换周期"},
        {"cause": "温度循环引起油体积变化，呼吸器不畅导致内压异常", "likelihood": "中",
         "evidence": "核对油位指示与环境温度变化是否同步", "action": "清理呼吸器、校核油位",
         "permanent": "加装油位/油温在线监测，设置趋势告警"},
        {"cause": "焊缝或铸件缺陷（砂眼）渗漏", "likelihood": "低",
         "evidence": "渗漏点是否位于焊缝/本体而非密封面", "action": "停电补焊或堵漏",
         "permanent": "评估整体更换，联系厂家做出厂质量追溯"},
    ],
    "SWITCH_MISPLACE": [
        {"cause": "机械连锁机构卡涩/磨损，刀闸位置指示与实际不一致", "likelihood": "高",
         "evidence": "做分合闸传动试验，观察连锁动作是否到位", "action": "禁止带接地合闸，停电检修连锁机构",
         "permanent": "更换磨损件并做五防逻辑复核，纳入传动试验定期项"},
        {"cause": "操作机构润滑不良或锈蚀导致动作不到位", "likelihood": "中",
         "evidence": "手动操作是否费力、有无卡滞异响", "action": "清洁润滑操作机构",
         "permanent": "建立机构润滑保养周期"},
        {"cause": "位置辅助开关/信号回路故障，遥信误报", "likelihood": "中",
         "evidence": "核对手车/刀闸实际机械位置与遥信是否一致", "action": "校验辅助开关与二次回路",
         "permanent": "更换位置开关，完善信号回路防误报校验"},
    ],
    "READING_ANOMALY": [
        {"cause": "电流/电压互感器二次回路接触不良或压降过大", "likelihood": "高",
         "evidence": "紧固二次端子、测量二次回路压降", "action": "紧固接线、消除接触电阻",
         "permanent": "加装二次回路在线监测"},
        {"cause": "三相负荷严重不平衡导致某相读数偏离", "likelihood": "中",
         "evidence": "用钳形表实测三相电流并比对表计读数", "action": "调整三相负荷分配",
         "permanent": "优化负荷分配方案，设置不平衡度告警"},
        {"cause": "表计/互感器本体故障或变比错误", "likelihood": "低",
         "evidence": "用标准表比对校验读数", "action": "校验或更换表计/互感器",
         "permanent": "纳入定期校验计划"},
    ],
    "GENERAL": [
        {"cause": "运行环境或工况偏离额定，需进一步现场取证", "likelihood": "中",
         "evidence": "补充现场照片/读数/温湿度等一手数据", "action": "加强监视，安排复核",
         "permanent": "完善该设备的监测与巡检基线"},
    ],
}

_LIKELIHOOD_ORDER = {"高": 0, "中": 1, "低": 2}


def analyze_rootcause(defect_type: Optional[str] = None, defect_level: Optional[str] = None,
                      description: Optional[str] = None, device_name: Optional[str] = None,
                      **_ignored: Any) -> Dict[str, Any]:
    """输出某类缺陷的根因分析（故障树 + 取证 + 处置 + 根治）。"""
    dtype = str(defect_type or "").upper()
    if dtype not in _FAULT_TREE:
        dtype = "GENERAL"
    tree = _FAULT_TREE[dtype]
    # 按可能性排序（高→低）
    causes = sorted(tree, key=lambda c: _LIKELIHOOD_ORDER.get(c["likelihood"], 3))
    level = str(defect_level or "GENERAL").upper()
    severity_note = {
        "CRITICAL": "属紧急缺陷：先按规程停运/隔离，再做根因排查，避免扩大为事故",
        "SERIOUS": "属严重缺陷：限期处置并复核，根因不排除前加强监视",
        "GENERAL": "属一般缺陷：按计划处置，同步收集取证数据",
        "MINOR": "属轻微缺陷：例行观察即可",
    }.get(level, "按计划处置")

    return {
        "deviceName": device_name,
        "defectType": dtype or "GENERAL",
        "defectLevel": level,
        "severityNote": severity_note,
        "rootCauses": causes,
        "method": "因果故障树分析（机理 → 取证 → 处置 → 根治，可解释）",
    }


def format_rootcause(result: Dict[str, Any]) -> str:
    """把根因分析结果组织成易读文本，供对话与报告展示。"""
    name = result.get("deviceName")
    head = f"「{name}」" if name else "该设备"
    lines = [f"{head}{result.get('defectType')}（{result.get('defectLevel')}）根因分析：{result.get('severityNote')}"]
    for i, c in enumerate(result.get("rootCauses", []), 1):
        lines.append(f"{i}. 根因（可能性{c['likelihood']}）：{c['cause']}")
        lines.append(f"   取证：{c['evidence']}")
        lines.append(f"   处置：{c['action']}；根治：{c['permanent']}")
    lines.append(f"分析方法：{result.get('method')}")
    return "\n".join(lines)
