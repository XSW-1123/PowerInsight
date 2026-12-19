"""两票工具：AI 拟票（操作票/工作票步骤草稿）+ 五防校验。

对齐 GB 26860 / DL 408「两票三制」：严禁无票工作，操作实行
「一人操作、一人监护唱票」。本工具的职责分工体现「可信 AI」：
LLM/模板负责「拟票」（发散、可能出错），后端五防规则引擎负责
「把关」（确定性校验，不合格禁止签发）。

步骤模板按设备类型与任务关键词确定性生成（规程条文化），
RAG 片段作为票面依据附注，保证离线降级模式同样可用。
"""
from typing import Any, Dict, List, Optional

from app.rag.retriever import knowledge_base


# 操作票步骤模板：按设备类型给出符合五防顺序的标准操作序列。
# 顺序即规则：核对 → 断断路器 → 验电 → 接地 → 遮栏监护 → 作业 → 拆接地 → 送电。
_OPERATION_TEMPLATES = {
    "SWITCHGEAR": [
        "核对{device}设备名称与编号无误，唱票复诵",
        "断开{device}断路器并确认分闸指示正确",
        "拉开{device}母线侧隔离开关",
        "在{device}两侧验明确无电压",
        "合上{device}接地刀闸并确认机械闭锁到位",
        "装设遮栏并悬挂「止步，高压危险」标示牌，设专人监护",
        "开展{task}，作业期间保持接地措施完好",
        "作业完成后清点工具人员，拉开{device}接地刀闸",
        "检查设备无遗留物，合上母线侧隔离开关",
        "合上{device}断路器恢复送电，核对运行指示正常",
    ],
    "TRANSFORMER": [
        "核对{device}设备名称与编号无误，唱票复诵",
        "断开{device}低压侧总断路器并确认分闸",
        "断开{device}高压侧断路器并确认分闸",
        "在{device}高低压两侧验明确无电压",
        "在{device}高压侧挂接地线一组",
        "装设遮栏并悬挂标示牌，设专人监护",
        "开展{task}，作业期间不得拆除接地线",
        "作业完成后清点工具人员，拆除临时接地线",
        "合上{device}高压侧断路器，再合低压侧总断路器恢复送电",
    ],
    "DEFAULT": [
        "核对{device}设备名称与编号无误，唱票复诵",
        "断开{device}电源侧断路器并确认分闸指示",
        "在{device}电源侧验明确无电压",
        "合上{device}接地刀闸（或挂接地线）",
        "装设遮栏并悬挂标示牌，设专人监护",
        "开展{task}",
        "作业完成后拆除接地措施",
        "检查无遗留物后合上断路器恢复送电",
    ],
}

# 工作票（作业许可）要点模板：工作票不强调操作顺序，强调安全措施。
_WORK_TICKET_ITEMS = [
    "确认{device}已停电并验电",
    "工作地点装设遮栏，悬挂「在此工作」标示牌",
    "邻近带电部位悬挂「止步，高压危险」标示牌",
    "工作班成员明确分工，指定专人监护",
    "开展{task}",
    "工作终结前全面检查，清点人员与工器具",
]


def generate_operation_steps(device_type: Optional[str], device_name: str,
                             task: str) -> List[str]:
    """按设备类型生成符合五防顺序的操作票步骤草稿。"""
    template = _OPERATION_TEMPLATES.get((device_type or "").upper(),
                                        _OPERATION_TEMPLATES["DEFAULT"])
    device = device_name or "目标设备"
    task = task or "检修作业"
    return [t.format(device=device, task=task) for t in template]


def generate_work_items(device_name: str, task: str) -> List[str]:
    """生成工作票安全措施与工作项草稿。"""
    device = device_name or "目标设备"
    task = task or "检修作业"
    return [t.format(device=device, task=task) for t in _WORK_TICKET_ITEMS]


def draft_operation_ticket(device_type: Optional[str], task: str,
                           device_id: Optional[int] = None) -> Dict[str, Any]:
    """拟票主入口：步骤草稿 + 规程依据（RAG 片段）。"""
    from app.services.java_client import java_client

    device_name = ""
    if device_id:
        device = java_client.get_device(int(device_id)) or {}
        device_name = device.get("deviceName", "")
        device_type = device_type or device.get("deviceType")
    steps = generate_operation_steps(device_type, device_name, task)
    kb_hits = knowledge_base.search("操作票 五防 高压开关柜 操作规程", top_k=2)
    return {
        "deviceName": device_name,
        "deviceType": device_type or "DEFAULT",
        "task": task,
        "steps": steps,
        "kbRefs": [h.get("source", "") for h in kb_hits],
        "note": "AI 拟票为草稿，须经人工核对与五防校验全部通过后方可签发。",
    }
