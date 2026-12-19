"""多 Agent 编排：巡检调度 Agent + 缺陷识别 Agent + 诊断 Agent + 工单 Agent。

双模式编排（AI 原生设计理念的一部分）：
- **大模型模式**：用户指令进入「自主任务循环」（`react_agent.ReactLoop`）——
  LLM 在工具清单中自主决策「下一步调用什么」，每一步都产生真实轨迹，
  最终答复 token 级流式吐出（on_delta），失败自动回退规则流程；
- **规则模式**（未配置大模型 / 循环失败兜底）：确定性的意图路由 + 流程编排，
  保证离线可跑、演示永不失败。

会话记忆（`agent.memory`）跨轮次保留巡检产物，支持「把刚才的缺陷开单」
这类追问，体现自主任务链的记忆与连续性。

并发隔离：本模块的编排状态（step / trace / involved）封装在「每请求一份」的
`_AgentSession` 中，`Orchestrator` 仅作为无状态入口。这样多个请求并发执行时
互不串扰（此前状态挂在全局单例上，实测会出现「设备查询混入工单 Agent」）。
"""
import re
import time
import uuid
from typing import Any, Callable, Dict, List, Optional, Tuple

from app.agent import memory as session_memory
from app.agent.actor import current_actor
from app.agent.prompts import DIAGNOSIS_PROMPT, PLAN_PROMPT, RECALL_PROMPT
from app.agent.react_agent import ReactLoop, _default_assignee
from app.agent.task_store import get_task_store
from app.config import get_settings
from app.labels import defect_cn, device_status_cn, level_cn, order_status_cn, priority_cn
from app.llm.client import llm_client
from app.rag.retriever import knowledge_base
from app.schemas import ChatRequest, ChatResponse, ToolTrace
from app.services.java_client import java_client
from app.tools.predictive import HEALTH_WARNING, forecast_one, forecast_portraits
from app.tools.rootcause import analyze_rootcause, format_rootcause
from app.tools.thermal import analyze_thermal
from app.tools.vision import detect_defect, read_meter

# 强关键词（咨询/工单类）：命中即优先判定，避免「怎么处理」被「异常」等执行类词抢走
_STRONG_INTENTS = {
    "INSPECT_ALL": ["全部设备", "所有设备", "全站巡检", "一键巡检", "全量巡检", "整站巡检", "巡检全部"],
    "KB_QUERY": ["怎么处理", "如何处理", "怎么办", "规程", "规定", "要求", "标准", "为什么", "依据", "注意事项", "怎么排查"],
    "WORKORDER": ["工单", "派单", "开单", "处理单", "维修单"],
    "SHIFT_LOG": ["交接班", "交班", "接班", "值班日志", "值班报告", "班报", "值班记录"],
    "TICKET": ["操作票", "工作票", "开票", "拟票", "两票", "五防"],
}

_INTENTS = {
    "ROOTCAUSE": ["根因", "根本原因", "根治", "溯源", "故障原因", "原因分析", "定位根因",
                  "为什么会坏", "怎么坏的", "深层原因"],
    "PREDICTIVE": ["预测", "劣化", "趋势预测", "健康趋势", "预测性维护", "健康画像",
                   "剩余寿命", "还能用多久", "何时更换", "什么时候检修", "健康评估"],
    "ENERGY": ["能耗", "电量", "碳排", "双碳", "用电情况", "负荷", "节能", "电费",
               "峰谷", "耗了多少", "用了多少电", "能效"],
    "INSPECT": ["巡检", "检查", "看看", "巡", "inspect", "排查"],
    "DEFECT_DETECT": ["识别", "缺陷", "照片", "图片", "图像", "detect"],
    "KB_QUERY": ["规程", "怎么处理", "如何处理", "要求", "标准", "为什么", "规定"],
    "WORKORDER": ["工单", "派单", "维修", "处理单"],
    "DEVICE_QUERY": ["台账", "设备", "健康度", "查询", "有哪些", "列表"],
}

# 缺陷类型 → 缺陷等级
_LEVEL_MAP = {
    "READING_ANOMALY": "GENERAL",
    "RUST": "GENERAL",
    "OIL_LEAK": "SERIOUS",
    "SWITCH_MISPLACE": "SERIOUS",
}

# 缺陷类型 → 中文检索意图（此前直接用英文枚举检索中文规程，命中率低）
_KIND_QUERY = {
    "READING_ANOMALY": "电表读数异常 三相电流不平衡",
    "RUST": "设备外壳锈蚀 除锈 防锈",
    "OIL_LEAK": "油浸设备 渗油 漏油 处置",
    "SWITCH_MISPLACE": "接地刀闸位置异常 高压开关柜 五防",
}

# 会话记忆追问模式：为上一轮缺陷补开工单 / 追问刚才的执行结果
_ORDER_FOLLOWUP_RE = re.compile(r"(开单|生成工单|创建工单|开个工单|派单|转工单|派个工单)")
_RECALL_RE = re.compile(
    r"(刚才|刚刚|上一轮|上次|之前|本轮).{0,14}(巡检|结果|发现|缺陷|报告|工单|情况|怎么样)"
    r"|(巡检|发现).{0,8}(了什么|到什么|结果)")

# 显式读表/OCR 意图（区分于一般巡检——仪表照片同样可走 YOLO 缺陷检测）
_METER_RE = re.compile(r"(读表|抄表|电表读数|仪表读数|OCR)")

# 半合成演示图集：与后端 /api/demo/** 静态托管、YOLO 服务共用同一数据源。
# 配置任一真实检测通道（YOLO/多模态）时，巡检结论即真实模型输出；
# 全部通道不可用时，图集类型与 hint 一致，演示叙事依然自洽。
_DEMO_DEFECT_IMAGES = {
    "RUST": ["rust-01", "rust-02", "rust-03"],
    "OIL_LEAK": ["oil-01", "oil-02", "oil-03"],
    "SWITCH_MISPLACE": ["switch-01", "switch-02", "switch-03"],
    "READING_ANOMALY": ["meter-01", "meter-02", "meter-03"],
}
_DEMO_NORMAL_IMAGES = ["normal-01", "normal-02"]


def _demo_image_url(defect_type: Optional[str], device: Optional[Dict[str, Any]],
                    seq: int = 0) -> str:
    """按缺陷类型（或设备健康度）确定性挑选演示图，返回可被各端解析的相对路径。"""
    dtype = defect_type
    if dtype is None and device is not None:
        health = device.get("healthScore")
        if health is not None:
            h = int(health)
            if h < 80:
                dtype = "SWITCH_MISPLACE" if device.get("deviceType") == "SWITCHGEAR" else "OIL_LEAK"
            elif h < 85:
                dtype = "RUST"
    names = _DEMO_DEFECT_IMAGES.get(dtype) if dtype else None
    if not names:
        names = _DEMO_NORMAL_IMAGES
    return f"/api/demo/{names[max(seq - 1, 0) % len(names)]}.jpg"


def _strong_intent(text: str) -> Optional[str]:
    """强关键词命中即返回意图（咨询/工单类优先，避免执行类词抢走）。"""
    low = text.lower()
    for intent, keywords in _STRONG_INTENTS.items():
        if any(kw in low for kw in keywords):
            return intent
    return None


def _classify(message: str, has_device: bool, raw: Optional[str] = None,
              use_llm: bool = True) -> str:
    """意图识别：优先用大模型，失败则规则匹配（强关键词优先 + 打分）。

    raw 为用户原始输入：强关键词必须以原始消息为准。此前多轮补全把上一轮的
    「怎么处理」拼进消息后，强关键词在拼接文本上命中，导致「查询当前工单情况」
    被误判为知识库查询。
    use_llm=False 用于「自主循环失败后的规则兜底」——此时不再重复消耗一次
    大模型调用，直接走关键词规则。
    """
    strong = _strong_intent(raw if raw is not None else message)
    if strong:
        return strong
    if use_llm and llm_client.available:
        result = llm_client.summarize(PLAN_PROMPT.format(message=message))
        if result:
            for intent in _INTENTS:
                if intent in result:
                    return intent
    low = message.lower()
    scores = {intent: sum(1 for kw in kws if kw.lower() in low) for intent, kws in _INTENTS.items()}
    best = max(scores, key=scores.get)
    if scores[best] == 0:
        # 不再默认按设备ID猜“巡检”。无法判断时明确进入对话兜底，绝不产生缺陷/工单副作用。
        return "CHAT"
    return best


def _normalize(text: str) -> str:
    """去除全部空白字符：用户说「1 号」与台账「1号」应视为同一写法。"""
    return re.sub(r"\s+", "", text or "")


def _resolve_device(message: str, device_id: Optional[int]) -> Optional[Dict[str, Any]]:
    """确定目标设备：优先按 ID，其次在消息中匹配设备名称/编号/序号。"""
    try:
        if device_id:
            return java_client.get_device(device_id)
        devices = java_client.query_devices()
        compact = _normalize(message)
        low = compact.lower()
        for dev in devices:
            name = _normalize(str(dev.get("deviceName", "")))
            code = _normalize(str(dev.get("deviceCode", ""))).lower()
            if name and name in compact:
                return dev
            if code and code in low:
                return dev
        # 「N号」序号：优先找名称里带「N号」的设备，找不到才按列表序号兜底。
        # 此前直接按列表顺序取第 N 个，而列表按更新时间排序，导致
        # 「巡检 1 号干式变压器」错位匹配到无关设备。
        m = re.search(r"(\d+)号", compact)
        if m and devices:
            ordinal = m.group(1) + "号"
            named = [d for d in devices if ordinal in _normalize(str(d.get("deviceName", "")))]
            if len(named) == 1:
                return named[0]
            idx = int(m.group(1)) - 1
            if 0 <= idx < len(devices):
                return devices[idx]
    except Exception:  # noqa: BLE001 - 后端不可用时降级
        return None
    return None


def _extract_url(message: str) -> Optional[str]:
    m = re.search(r"https?://\S+", message)
    return m.group(0) if m else None


# 红外测温场景：消息提及红外/测温/温度，或图片名带 ir- 前缀
_THERMAL_RE = re.compile(r"(红外|测温|热成像|温度|热点)")


def _is_thermal(message: str, image_url: Optional[str]) -> bool:
    return bool(_THERMAL_RE.search(message or "") or (image_url and "ir-" in image_url.lower()))


_MD_PATTERN = re.compile(r"(\*\*|`+|^#+\s*|-\s{2,})", re.M)


def _strip_markdown(text: str) -> str:
    """去掉知识库片段中的 markdown 记号，聊天回答按纯文本展示。"""
    return _MD_PATTERN.sub("", text or "")


def _first_sentences(text: str, limit: int = 140) -> str:
    """从规程段落中截取前若干完整句子，避免生硬截断产生「并第一；」这类破碎文本。"""
    parts = re.split(r"[。；\n]+", _strip_markdown(text or ""))
    buf = ""
    for part in parts:
        # 去掉句尾悬挂的顿号/逗号，避免拼接后出现「、。」这类破碎标点
        part = part.strip().rstrip("、，, ")
        if not part:
            continue
        if buf and len(buf) + len(part) > limit:
            break
        buf += part + "。"
    return buf.strip() or (text or "")[:limit]


# 指代词：出现时需要用上文补全问题（多轮对话）
_PRONOUNS = ("它", "这个", "该", "此", "上述", "刚才", "然后", "还有", "那")

# 问候、致谢、能力询问：必须独立路由，绝不能继承上一轮巡检上下文，更不能写业务数据。
_SMALLTALK_RE = re.compile(
    r"^(你好|您好|hi|hello|嗨|在吗|早上好|上午好|中午好|下午好|晚上好|"
    r"谢谢|多谢|感谢|辛苦了|再见|拜拜|你是谁|你叫什么|你能做什么|你会什么|"
    r"怎么用|使用帮助|帮助|help)[呀啊吗呢吧哦\s!！?？,，。.]*$",
    re.IGNORECASE,
)
_CAPABILITY_RE = re.compile(r"(你能做什么|你会什么|有什么功能|怎么用|使用帮助|帮助|help)", re.IGNORECASE)


def _is_smalltalk(message: str) -> bool:
    return bool(_SMALLTALK_RE.match((message or "").strip()))


def _needs_context(message: str) -> bool:
    """只有明确指代/追问才继承上文；短句不等于追问，避免“你好”被拼成巡检指令。"""
    text = (message or "").strip()
    if any(p in text for p in _PRONOUNS):
        return True
    return bool(re.search(r"(还有|继续|再|换成|呢[?？]?$|怎么样[?？]?$)", text))


def _augment(message: str, history: Optional[List[Dict[str, str]]]) -> str:
    """多轮上下文补全：仅在明确指代或追问时拼接上一轮用户问题。"""
    if not history or _is_smalltalk(message) or not _needs_context(message):
        return message
    last_user = ""
    for item in reversed(history):
        if str(item.get("role", "")) == "user" and item.get("content"):
            last_user = str(item["content"])
            break
    if not last_user or last_user == message:
        return message
    return f"{last_user} {message}"


class _AgentSession:
    """单次请求的编排会话：状态随请求创建、随请求销毁，天然并发安全。"""

    def __init__(self, on_event=None, on_delta: Optional[Callable[[str], None]] = None) -> None:
        self.step = 0
        self.trace: List[ToolTrace] = []
        self.involved: List[str] = []
        self.history: List[Dict[str, str]] = []
        self.session_id: str = ""
        self.image_url: Optional[str] = None
        self.started_at = time.perf_counter()
        self.run_id: Optional[str] = None
        self.execution_mode = "DETERMINISTIC_WORKFLOW"
        self.task_status = "COMPLETED"
        self.pending_approval: Optional[Dict[str, Any]] = None
        # SSE 流式回调：每产生一步轨迹即推送（None 时零开销）
        self.on_event = on_event
        # 最终答复 token 级流式回调（仅大模型模式使用；None 时零开销）
        self.on_delta = on_delta

    def _llm_messages(self, prompt: str) -> List[Dict[str, str]]:
        """把最近若干轮对话作为上下文，附在本次提问之前。"""
        msgs = [
            {"role": str(h.get("role", "user")), "content": str(h.get("content", ""))}
            for h in self.history
            if str(h.get("role", "")) in ("user", "assistant")
        ][-6:]
        msgs.append({"role": "user", "content": prompt})
        return msgs

    def _record(self, agent: str, thought: str, action: Optional[str] = None,
                action_input: Optional[Dict[str, Any]] = None, observation: Any = None,
                duration_ms: Optional[int] = None) -> None:
        self.step += 1
        item = ToolTrace(
            step=self.step, agent=agent, thought=thought,
            action=action, action_input=action_input, observation=observation,
            durationMs=duration_ms,
        )
        self.trace.append(item)
        if self.run_id:
            try:
                get_task_store().append_step(self.run_id, item.step, item.agent, item.thought,
                                             item.action, item.action_input, item.observation, item.durationMs)
            except Exception:  # 持久化失败不影响在线答复，但保留服务端错误日志
                import logging
                logging.getLogger(__name__).exception("Agent 轨迹持久化失败")
        if self.on_event is not None:
            try:
                self.on_event(item)
            except Exception:  # noqa: BLE001 - 推送失败不影响编排
                pass
        if agent not in self.involved:
            self.involved.append(agent)

    def _response(self, session_id: str, answer: str,
                  defect_no: Optional[str] = None, order_no: Optional[str] = None) -> ChatResponse:
        if self.run_id:
            get_task_store().update_mode(self.run_id, self.execution_mode)
            if self.task_status == "RUNNING":
                self.task_status = "COMPLETED"
                get_task_store().update_status(self.run_id, "COMPLETED")
        return ChatResponse(sessionId=session_id, answer=answer,
                            agentsInvolved=self.involved, trace=self.trace,
                            defectNo=defect_no, workOrderNo=order_no,
                            mode="llm" if self.execution_mode == "REACT_TOOL_CALLING" else "rule",
                            executionMode=self.execution_mode,
                            authMode="DELEGATED_USER" if current_actor().delegated else "SERVICE_AGENT",
                            runId=self.run_id, taskStatus=self.task_status,
                            pendingApproval=self.pending_approval,
                            runMs=int((time.perf_counter() - self.started_at) * 1000),
                            imageUrl=self.image_url)

    def run(self, req: ChatRequest, on_event=None, on_delta=None) -> ChatResponse:
        base_session_id = req.sessionId or str(uuid.uuid4())
        # 会话记忆按真实用户隔离，调用方不能通过伪造 sessionId 读取他人的缺陷/工单上下文。
        actor = current_actor()
        prefix = f"{actor.username}:"
        session_id = (base_session_id if base_session_id.startswith(prefix) else prefix + base_session_id) \
            if actor.delegated else base_session_id
        self.session_id = session_id
        self.history = list(req.history or [])
        self.image_url = req.imageUrl
        self.on_delta = on_delta
        # 多轮上下文补全：短问题或含指代词时拼接上一轮用户问题
        message = _augment(req.message, self.history)

        # 问候/致谢/能力询问是独立对话，必须在任何业务工具之前截断。
        if _is_smalltalk(req.message):
            self._record("PlannerAgent", "识别为问候/致谢/能力询问，仅对话回复，不调用业务工具")
            return self._chat_flow(session_id, req.message)

        # 会话记忆优先级最高：追问上一轮的执行结果 / 为刚才的缺陷补开工单
        self.run_id = get_task_store().create_run(
            session_id, current_actor(), "DETERMINISTIC_WORKFLOW")
        self.task_status = "RUNNING"
        memory_flow = self._memory_flow(session_id, req.message)
        if memory_flow is not None:
            return memory_flow

        # 全站巡检保持确定性规则编排（演示可靠性与节奏可控）
        if _strong_intent(req.message) == "INSPECT_ALL":
            self._record("PlannerAgent", "识别用户意图为 INSPECT_ALL，开始拆解任务")
            return self._inspect_all_flow(session_id)

        # 交接班日志：固定产物结构，走确定性聚合（演示可靠）
        if _strong_intent(req.message) == "SHIFT_LOG":
            self._record("PlannerAgent", "识别用户意图为 SHIFT_LOG，开始聚合本班业务事件")
            return self._shift_log_flow(session_id)

        # 两票（操作票/工作票）：AI 拟票 + 五防规则引擎把关，确定性编排
        if _strong_intent(req.message) == "TICKET":
            self._record("PlannerAgent", "识别用户意图为 TICKET，开始拟票与五防校验")
            return self._ticket_flow(session_id, req.message, req.deviceId)

        # 大模型模式：进入自主任务循环，由 LLM 决定工具调用序列；
        # 循环失败（LLM 异常 / 超步数）自动回退规则流程，演示永不失败
        if llm_client.available:
            answer, order_no = self._react_flow(req, message)
            if answer is not None:
                last_defect_no = session_memory.get(session_id).get("last_defect", {}).get("no")
                return self._response(session_id, answer, last_defect_no, order_no)
            self.execution_mode = "DETERMINISTIC_WORKFLOW"
            self.task_status = "RUNNING"
            if self.run_id:
                get_task_store().update_status(self.run_id, "RUNNING")
            self._record("PlannerAgent", "自主循环未完成，回退确定性规则流程", "fallback_rule")

        intent = _classify(message, req.deviceId is not None, raw=req.message, use_llm=False)
        self._record("PlannerAgent", f"识别用户意图为 {intent}，开始拆解任务")

        # 规则模式红外测温前置分支：带图且命中测温关键词/ir- 命名，直接进入测温流
        # （放在意图分发之前，避免「分析红外图」被台账/巡检意图抢走；纯文字温度咨询不受影响）
        rule_image_url = _extract_url(message) or self.image_url
        if rule_image_url and _is_thermal(req.message, rule_image_url):
            device = _resolve_device(message, req.deviceId)
            return self._thermal_flow(session_id, rule_image_url, device)

        if intent == "KB_QUERY":
            return self._kb_flow(session_id, message)
        if intent == "CHAT":
            return self._chat_flow(session_id, req.message, unknown=True)
        if intent == "DEVICE_QUERY":
            return self._device_flow(session_id, message)
        if intent == "WORKORDER":
            return self._workorder_flow(session_id, message)
        if intent == "DEFECT_DETECT":
            return self._defect_flow(session_id, message, req.deviceId)
        if intent == "ROOTCAUSE":
            return self._rootcause_flow(session_id, message, req.deviceId)
        if intent == "PREDICTIVE":
            return self._predictive_flow(session_id, message, req.deviceId)
        if intent == "ENERGY":
            return self._energy_flow(session_id, message)
        if intent == "INSPECT_ALL":
            return self._inspect_all_flow(session_id)
        return self._inspect_flow(session_id, message, req.deviceId)

    # ---------------- 自主任务循环 / 会话记忆 ----------------

    def _ticket_flow(self, session_id: str, message: str,
                     device_id: Optional[int]) -> ChatResponse:
        """两票流程：AI 拟票（规程模板 + RAG 依据）→ 五防规则引擎校验 → 草稿落库。

        安全分工：AI 负责「拟」（发散），规则引擎负责「审」（确定性把关），
        五防未全部通过的票在业务后端禁止签发——「严禁无票工作」落到代码里。
        """
        from app.tools.ticket import draft_operation_ticket

        device = _resolve_device(message, device_id)
        # 任务描述：剔除意图词与设备名，保留作业内容（如「停电检修」）
        task = message
        for kw in ("操作票", "工作票", "开票", "拟票", "两票", "五防", "帮我", "请", "开一张", "生成"):
            task = task.replace(kw, " ")
        if device:
            task = task.replace(str(device.get("deviceName", "")), " ")
        task = " ".join(task.split()) or "停电检修"
        try:
            draft = draft_operation_ticket(
                device.get("deviceType") if device else None,
                task, device.get("id") if device else None)
            steps = draft["steps"]
            self._record("TicketAgent",
                         f"依据规程拟出 {len(steps)} 步操作序列（{draft.get('deviceName') or '通用'}）",
                         "draft_operation_ticket",
                         {"deviceType": draft.get("deviceType")})
            checks = java_client.check_ticket_steps(steps)
            passed = sum(1 for c in checks if c.get("pass"))
            self._record("TicketAgent", f"五防校验 {passed}/{len(checks)} 项通过",
                         "check_operation_steps", {"passed": passed})
            from datetime import datetime, timedelta
            planned_start = datetime.now() + timedelta(minutes=5)
            payload = {
                "ticketType": "OPERATION",
                "deviceId": device.get("id") if device else None,
                "title": f"{draft.get('deviceName') or '配电房设备'}{task[:18]}操作票",
                "content": f"AI 依据《高压开关柜五防与操作规程》拟票：{task}",
                "steps": steps,
                "operatorName": "李维修",
                "guardian": "张巡检",
                "plannedStart": planned_start.isoformat(timespec="seconds"),
                "plannedEnd": (planned_start + timedelta(hours=4)).isoformat(timespec="seconds"),
            }
            saved = java_client.create_ticket(payload)
            ticket_no = saved.get("ticketNo", "")
            self._record("TicketAgent", f"草稿票 {ticket_no} 已落库，待签发",
                         "create_ticket", {"ticketNo": ticket_no})
            lines = [f"已生成操作票草稿 **{ticket_no}**（{payload['title']}），"
                     f"五防校验 {passed}/{len(checks)} 项通过："]
            for c in checks:
                mark = "✅" if c.get("pass") else "❌"
                lines.append(f"- {mark} {c.get('name')}")
            lines.append(f"规程依据：{'、'.join(draft.get('kbRefs', [])) or '站内规程知识库'}")
            lines.append("提示：草稿须由签发人核对无误后签发，五防未全部通过系统禁止签发。")
            session_memory.update(session_id, last_ticket={"no": ticket_no})
            return self._response(session_id, "\n".join(lines))
        except Exception as exc:  # noqa: BLE001 - 后端不可用时优雅降级
            self._record("TicketAgent", f"拟票失败：{exc}")
            return self._response(
                session_id,
                f"拟票流程未能完成：{exc}。请确认业务后端在线后重试，"
                "或在「两票管理」页手工拟票。")

    def _react_flow(self, req: ChatRequest, message: str) -> Tuple[Optional[str], Optional[str]]:
        """大模型自主任务循环：成功返回 (最终答复, 工单编号)，失败返回 (None, None)。"""
        try:
            loop = ReactLoop(self, on_delta=self.on_delta)
            answer = loop.run(message, self.history, req.deviceId)
            if answer is not None:
                self.execution_mode = "REACT_TOOL_CALLING"
        except Exception as exc:  # noqa: BLE001
            self._record("PlannerAgent", f"自主循环异常：{exc}", "fallback_rule")
            return None, None
        if answer is None:
            return None, None
        order_no = session_memory.get(self.session_id).get("last_order", {}).get("no")
        return answer, order_no

    def _predictive_flow(self, session_id: str, message: str,
                         device_id: Optional[int]) -> ChatResponse:
        """预测性维护：健康画像 + 劣化趋势 + 剩余安全窗口 + 维护建议。

        设备确定性：优先按 ID/名称定位单台设备；未定位到则对全站在册设备做批量画像。
        模型确定性可解释（见 tools.predictive），无需大模型即可跑通。
        """
        device = _resolve_device(message, device_id)
        try:
            if device:
                defects = java_client.list_device_defects(int(device["id"]))
                self._record("PredictiveMaintenanceAgent",
                             f"融合 {device.get('deviceName')} 的 {len(defects)} 条历史缺陷做劣化建模",
                             "predict_health", {"deviceId": device.get("id")})
                p = forecast_one(device, defects)
                self._record("PredictiveMaintenanceAgent",
                             f"输出健康画像：风险 {p['riskLevel']}，趋势 {p['trend']}",
                             "predict_health", {"deviceId": device.get("id")},
                             f"health={p['healthScore']} projectedDays={p['projectedDaysToWarning']}")
                return self._response(session_id, self._format_portrait(p))

            devices = java_client.query_devices(size=50)
            items = [{"device": d, "defects": java_client.list_device_defects(int(d["id"]))}
                     for d in devices]
            self._record("PredictiveMaintenanceAgent",
                         f"对全站 {len(items)} 台设备做批量健康画像与劣化预测",
                         "predict_health", {"scope": "ALL"})
            result = forecast_portraits(items)
            need = [p for p in result["portraits"] if p["riskLevel"] in ("CRITICAL", "HIGH")]
            lines = [f"已完成 {result['total']} 台设备的健康画像：平均健康度 {result['avgHealthScore']}，"
                     f"其中 {result['needActionCount']} 台需要近期处置。"]
            for p in need[:5]:
                window = (f"预计 {p['projectedDaysToWarning']} 天后跌破预警线"
                          if p.get("projectedDaysToWarning") is not None else "已低于预警线")
                lines.append(f"- {p['deviceName']}：健康度 {p['healthScore']}，风险 {p['riskLevel']}，{window}")
            if not need:
                lines.append("当前无高/紧急风险设备，建议按既定巡检周期例行巡检。")
            return self._response(session_id, "\n".join(lines))
        except Exception as exc:  # noqa: BLE001 - 后端/模型不可用时降级
            self._record("PredictiveMaintenanceAgent", f"健康预测失败：{exc}")
            return self._response(session_id, f"健康预测失败：{exc}")

    def _shift_log_flow(self, session_id: str) -> ChatResponse:
        """交接班日志：聚合本班巡视/缺陷/工单/环境联动与遗留事项，
        按《变电运维管理规定》交接班内容结构输出。"""
        try:
            log = java_client.shift_log_today()
        except Exception as exc:  # noqa: BLE001
            self._record("WorkOrderAgent", f"交接班数据聚合失败：{exc}")
            return self._response(session_id, f"交接班数据暂无法读取（业务后端可能未启动）：{exc}")
        self._record("WorkOrderAgent", "聚合本班巡视、缺陷、工单与环境联动事件",
                     "shift_log", {}, {"inspections": len(log.get("inspections") or []),
                                          "defects": len(log.get("defectsToday") or [])})

        lines: List[str] = [f"《交接班值班日志》  {log.get('date')}"]
        insp = log.get("inspections") or []
        if insp:
            done = sum(1 for t in insp if t.get("status") == "FINISHED")
            lines.append(f"一、巡视执行：本班共执行巡检 {len(insp)} 项，完成 {done} 项。")
            for t in insp[:5]:
                lines.append(f"- {t.get('taskNo')}（{t.get('assignee') or '巡检 Agent'}）：{t.get('remark') or '例行巡检'}")
        else:
            lines.append("一、巡视执行：本班暂无巡视记录。")

        defects = log.get("defectsToday") or []
        lines.append(f"二、缺陷情况：本班新发现缺陷 {len(defects)} 项，闭环 {log.get('defectsClosedToday', 0)} 项。")
        for d in defects[:5]:
            lines.append(f"- {d.get('defectNo')}：{d.get('description')}【{d.get('status')}】")

        lines.append(f"三、工单流转：本班新开工单 {log.get('ordersCreatedToday', 0)} 张，"
                     f"闭环 {log.get('ordersClosedToday', 0)} 张，当前未闭环 {log.get('ordersOpen', 0)} 张。")

        env_events = log.get("envEvents") or []
        if env_events:
            lines.append(f"四、环境与联动：本班环境联动自动执行 {len(env_events)} 次。")
            for e in env_events[:4]:
                lines.append(f"- {e.get('time')} {e.get('room')}：{e.get('content')}")
        else:
            lines.append("四、环境与联动：本班无环境越限与联动事件，动环运行正常。")

        open_defects = log.get("openDefects") or []
        overdue = log.get("slaOverdueCount", 0)
        lines.append("五、遗留事项（请接班人员继续跟进）：")
        if open_defects:
            for d in open_defects[:6]:
                tag = "【已超消缺时限】" if d.get("slaOverdue") else ""
                lines.append(f"- 缺陷 {d.get('defectNo')}（{d.get('level')}）{tag}：{d.get('description')}")
        else:
            lines.append("- 无未闭环缺陷。")
        if log.get("ordersOpen"):
            lines.append(f"- 未闭环工单 {log.get('ordersOpen')} 张，请按优先级跟进。")
        if overdue:
            lines.append(f"⚠ 其中 {overdue} 项缺陷已超出消缺时限，须按缺陷管理制度逐级汇报。")
        return self._response(session_id, "\n".join(lines))

    def _energy_flow(self, session_id: str, message: str) -> ChatResponse:
        """能耗与双碳问答：能耗总览 + 主动预警 + 节能建议，引用实测指标回答。"""
        try:
            ov = java_client.energy_overview()
        except Exception as exc:  # noqa: BLE001
            self._record("EnergyAgent", f"能耗数据读取失败：{exc}")
            return self._response(session_id, f"能耗数据暂无法读取（业务后端可能未启动）：{exc}")
        self._record("EnergyAgent", "查询能耗总览（今日/本月电量、峰平谷、碳排、负荷率）",
                     "energy_overview", {},
                     {"todayKwh": ov.get("todayKwh"), "loadRateNow": ov.get("loadRateNow"),
                      "peakValleyRatio": ov.get("peakValleyRatio")})
        alerts: List[Dict[str, Any]] = []
        try:
            alerts = java_client.energy_alerts()
        except Exception:  # noqa: BLE001 - 预警缺失不阻塞能耗回答
            pass
        self._record("EnergyAgent", f"检查主动预警：当前 {len(alerts)} 条越限/超期事项",
                     "energy_alerts", {}, len(alerts))

        lines = [
            f"今日全站用电 {ov.get('todayKwh')} kWh，本月累计 {ov.get('monthKwh')} kWh；"
            f"折合碳排放 {ov.get('carbonTodayKg')} kg（按全国电网因子 {ov.get('gridFactor', 0.5566)} kgCO₂/kWh 折算）。",
            f"当前负荷 {ov.get('nowKw')} kW，负荷率 {ov.get('loadRateNow')}%；"
            f"峰/平/谷电量 {ov.get('peakKwh')}/{ov.get('flatKwh')}/{ov.get('valleyKwh')} kWh，峰谷比 {ov.get('peakValleyRatio')}。",
        ]
        if alerts:
            lines.append(f"当前有 {len(alerts)} 条主动预警，需优先关注："
                         + "；".join(f"{a.get('type')}（{(a.get('deviceName') or a.get('defectNo') or '全站')}）"
                                     for a in alerts[:3]) + "。")
        tips = ov.get("suggestions") or []
        if tips:
            lines.append("节能建议：")
            lines.extend(f"- {t.get('title')}：{t.get('detail')}" for t in tips[:3])
        return self._response(session_id, "\n".join(lines))

    def _rootcause_flow(self, session_id: str, message: str,
                        device_id: Optional[int]) -> ChatResponse:
        """根因分析：因果故障树回答「为什么发生、如何根治」。

        缺陷类型来源优先级：会话记忆中的最近缺陷 > 目标设备最近一条缺陷 > 消息关键词。
        """
        device = _resolve_device(message, device_id)
        dtype: Optional[str] = None
        level: Optional[str] = None
        last_defect = (session_memory.get(session_id) or {}).get("last_defect") or {}
        if last_defect:
            dtype = last_defect.get("type")
            level = last_defect.get("level")
        if device and not dtype:
            try:
                defects = java_client.list_device_defects(int(device["id"]))
            except Exception:  # noqa: BLE001 - 后端不可用时降级
                defects = []
            if defects:
                dtype = defects[0].get("defectType")
                level = defects[0].get("defectLevel")
        if not dtype:
            for kw, t in (("锈", "RUST"), ("油", "OIL_LEAK"), ("渗", "OIL_LEAK"),
                          ("刀闸", "SWITCH_MISPLACE"), ("开关", "SWITCH_MISPLACE"),
                          ("连锁", "SWITCH_MISPLACE"), ("读数", "READING_ANOMALY"),
                          ("电压", "READING_ANOMALY"), ("电流", "READING_ANOMALY")):
                if kw in message:
                    dtype = t
                    break
        self._record("RootCauseAgent",
                     f"对{device.get('deviceName') if device else '该缺陷'}做因果故障树分析",
                     "rootcause_analysis", {"defectType": dtype or "GENERAL"})
        result = analyze_rootcause(dtype, level, device_name=(device or {}).get("deviceName"))
        self._record("RootCauseAgent",
                     f"输出 {len(result.get('rootCauses', []))} 条候选根因与根治措施",
                     "rootcause_analysis", {"defectType": result.get("defectType")})
        return self._response(session_id, format_rootcause(result))

    @staticmethod
    def _format_portrait(p: Dict[str, Any]) -> str:
        lines = [f"设备「{p['deviceName']}」健康画像：当前健康度 {p['healthScore']}，"
                 f"劣化趋势 {p['trend']}，风险等级 {p['riskLevel']}。"]
        if p.get("projectedDaysToWarning") is not None:
            lines.append(f"按当前劣化速率，预计 {p['projectedDaysToWarning']} 天后健康度将跌破预警线（{HEALTH_WARNING}）。")
        else:
            lines.append("当前劣化速率平缓，暂无预警时间窗。")
        if p.get("suggestions"):
            lines.append("维护建议：")
            lines.extend(f"- {s}" for s in p["suggestions"])
        return "\n".join(lines)

    def _memory_flow(self, session_id: str, message: str) -> Optional[ChatResponse]:
        """会话记忆流：追问执行结果 / 为刚才的缺陷补开工单。记忆不足时返回 None 走常规流程。"""
        mem = session_memory.get(session_id)
        if not mem:
            return None
        if _ORDER_FOLLOWUP_RE.search(message) and mem.get("last_defect"):
            return self._memory_create_order_flow(session_id, mem)
        if _RECALL_RE.search(message):
            return self._memory_recall_flow(session_id, message, mem)
        return None

    def _memory_create_order_flow(self, session_id: str, mem: Dict[str, Any]) -> ChatResponse:
        d = mem["last_defect"]
        dtype = defect_cn(str(d.get("type") or "GENERAL"))
        self._record("WorkOrderAgent", f"读取会话记忆：复用上一轮登记的缺陷 {d.get('no')}，直接开单",
                     "memory_recall", {"defect": d.get("no")}, {"type": d.get("type"), "level": d.get("level")})
        assignee = _default_assignee()
        priority = {"SERIOUS": "HIGH", "CRITICAL": "URGENT"}.get(str(d.get("level")), "MIDDLE")
        title = f"{dtype}处理" + (f"：{d['deviceName']}" if d.get("deviceName") else "")
        try:
            order = self._guarded_tool("create_work_order", {
                "defect_id": d.get("id"), "device_id": d.get("deviceId"),
                "title": title, "content": d.get("suggestion") or d.get("description") or "按规程处置",
                "assignee": assignee, "priority": priority,
            })
            if order.get("approvalRequired"):
                return self._response(session_id, self.pending_approval["summary"])
            if order.get("error"):
                raise RuntimeError(order["error"])
            order_no = order.get("orderNo")
        except Exception as exc:  # noqa: BLE001
            self._record("WorkOrderAgent", f"工单生成失败：{exc}")
            return self._response(session_id,
                                  f"会话记忆中已有缺陷 {d.get('no')}（{dtype}），但生成工单失败：{exc}")
        session_memory.update(self.session_id, last_order={
            "no": order_no, "title": title, "assignee": assignee, "defectNo": d.get("no")})
        self._record("WorkOrderAgent", "依据会话记忆生成维修工单", "workorder_create",
                     {"defect": d.get("no")}, order_no)
        return self._response(
            session_id,
            f"已复用会话记忆中的缺陷 {d.get('no')}（{dtype}），生成维修工单 {order_no} 并派发 {assignee} 处理。"
            f"可在「工单闭环」页跟踪进度。",
            d.get("no"), order_no)

    def _memory_recall_flow(self, session_id: str, message: str, mem: Dict[str, Any]) -> Optional[ChatResponse]:
        # 记忆里没有任何可回忆的执行产物时不拦截，交给常规流程
        if not (mem.get("findings") or mem.get("last_defect") or mem.get("last_order")):
            return None
        self._record("DiagnosisAgent", "读取会话记忆，回答关于刚才执行的追问", "memory_recall",
                     {"message": message})
        if llm_client.available:
            import json as _json
            text = llm_client.chat(self._llm_messages(
                RECALL_PROMPT.format(memory=_json.dumps(mem, ensure_ascii=False, default=str)[:1200],
                                     message=message)))
            if text:
                return self._response(session_id, text)
        # 规则模板兜底
        lines: List[str] = []
        findings = mem.get("findings") or []
        if findings:
            defect_items = [f for f in findings if f.get("defectType") != "NORMAL"]
            lines.append(f"刚才的全站巡检共检查 {len(findings)} 台设备，发现缺陷 {len(defect_items)} 项。")
            for f in defect_items:
                dev = f.get("device") or {}
                line = f"- {dev.get('deviceName')}：{defect_cn(str(f.get('defectType')))}"
                if f.get("defectNo"):
                    line += f"（缺陷 {f['defectNo']}"
                    if f.get("orderNo"):
                        line += f"，工单 {f['orderNo']}"
                    line += "）"
                lines.append(line)
        else:
            d = mem.get("last_defect") or {}
            if d:
                lines.append(f"刚才登记了缺陷 {d.get('no')}（{defect_cn(str(d.get('type') or ''))}，{level_cn(str(d.get('level') or 'GENERAL'))}）。")
        o = mem.get("last_order") or {}
        if o.get("no"):
            lines.append(f"已生成工单 {o['no']}，处理人 {o.get('assignee') or '待派发'}。")
        return self._response(session_id, "\n".join(lines))

    # ---------------- 各 Agent 流程 ----------------

    def _chat_flow(self, session_id: str, message: str, unknown: bool = False) -> ChatResponse:
        """纯对话兜底：问候、致谢、能力介绍或无法归类的输入，绝不写业务数据。"""
        text = (message or "").strip()
        if _CAPABILITY_RE.search(text):
            answer = ("我可以协助：查询设备台账、按规程检索处置依据、分析巡检照片/红外图、"
                      "发起单设备或全站巡检、查询工单、拟操作票并做五防校验、做历史电量核算。"
                      "涉及写缺陷或工单时，我会先说明依据并受权限与幂等约束。")
        elif any(k in text for k in ("谢谢", "多谢", "感谢", "辛苦")):
            answer = "不客气。需要继续查设备、规程或单据时直接告诉我。"
        elif any(k in text for k in ("再见", "拜拜")):
            answer = "再见，值班期间注意安全。"
        elif any(k in text for k in ("你好", "您好", "hi", "hello", "嗨", "在吗",
                                      "早上好", "上午好", "中午好", "下午好", "晚上好")):
            answer = "你好，我是智巡电务值班助手。可以帮你查设备、查规程、巡检、跟踪缺陷工单或核算电量。"
        elif unknown:
            answer = ("这句话我还不能确定具体业务意图。请说明设备名称/编号和要做的事，"
                      "例如「巡检2号高压开关柜」「查询当前工单」或「接地刀闸异常怎么处理」。"
                      "为避免误写台账，我不会猜测执行。")
        else:
            answer = "请说明具体设备与要办理的业务，我不会在意图不明确时自动创建缺陷或工单。"
        return self._response(session_id, answer)

    def _inspect_all_flow(self, session_id: str) -> ChatResponse:
        """全站自主巡检：Planner 把「巡检全部设备」拆解为逐台执行的多步任务链。

        Agent 自主完成：取台账 → 逐台识别（健康度低于阈值的设备确定性注入与
        状态相符的缺陷线索）→ 缺陷落库 → 严重缺陷自动开单 → 汇总生成巡检报告。
        每台设备推送一条轨迹（SSE 实时可见），终点产物是一份可复制的值班报告。
        """
        devices = []
        try:
            devices = java_client.query_devices()
        except Exception as exc:  # noqa: BLE001
            self._record("InspectionSchedulerAgent", f"设备台账读取失败：{exc}")
        if not devices:
            return self._response(session_id, "设备台账暂无法读取（业务后端可能未启动），全站巡检无法执行。")

        total = len(devices)
        self._record("PlannerAgent", f"拆解任务：对全站 {total} 台设备逐一执行「识别 → 诊断 → 落库 → 开单」，完成后生成巡检报告",
                     "plan_full_inspection", {"devices": total})

        findings: List[Dict[str, Any]] = []   # 缺陷发现
        normal = 0
        suggestion_cache: Dict[str, str] = {}

        for idx, dev in enumerate(devices, 1):
            name = str(dev.get("deviceName", f"设备{dev.get('id')}"))
            code = str(dev.get("deviceCode", ""))
            health = dev.get("healthScore")
            # 巡检照片取自演示图集（按设备健康度确定性挑选，含参照物与缺陷部位）；
            # 配置 YOLO/多模态通道时结论为真实检测输出，hint 仅在演示模式兜底
            defect_hint = None
            if health is not None:
                h = int(health)
                if h < 80:
                    defect_hint = "SWITCH_MISPLACE" if dev.get("deviceType") == "SWITCHGEAR" else "OIL_LEAK"
                elif h < 85:
                    defect_hint = "RUST"
            image_url = _demo_image_url(defect_hint, dev, seq=idx)
            vision = detect_defect(image_url, hint=defect_hint)
            # 视觉证据必须写入持久轨迹：审批在新会话中执行，execute_approved
            # 只能从 action=vision_detect 的轨迹步恢复同一图片的识别结果。
            self._record("DefectDetectionAgent", f"识别 {name} 巡检照片（{idx}/{total}）",
                         "vision_detect", {"image_url": image_url, "detect_type": "DEFECT"}, vision)
            defect_type = vision.get("defectType") or "NORMAL"

            if defect_type == "NORMAL":
                normal += 1
                self._record("InspectionSchedulerAgent", f"巡检 {name}（{idx}/{total}）：未发现明显缺陷",
                             "batch_inspect", {"device": code, "photo": image_url},
                             {"health": health, "result": "正常"})
                findings.append({"device": dev, "defectType": "NORMAL", "photo": image_url})
                continue

            level = _LEVEL_MAP.get(defect_type, "GENERAL")
            # 演练图集不是现场证据：生产默认只提示线索，不写真实缺陷台账。
            if "/api/demo/" in image_url and not get_settings().demo_auto_defects:
                self._record("InspectionSchedulerAgent",
                             f"巡检 {name}（{idx}/{total}）：演示线索 {defect_cn(defect_type)}，未落库",
                             "batch_inspect", {"device": code, "photo": image_url},
                             {"result": "仅线索", "defectType": defect_type})
                findings.append({"device": dev, "defectType": defect_type, "level": level,
                                 "photo": image_url, "unverified": True})
                continue
            # 处置建议按缺陷类型缓存检索，避免逐台重复查询
            if defect_type not in suggestion_cache:
                hits = knowledge_base.search(_KIND_QUERY.get(defect_type, f"{defect_type} 处置"), top_k=1)
                suggestion_cache[defect_type] = _first_sentences(hits[0]["content"]) if hits else "请按规程停机检查并复核"
            suggestion = suggestion_cache[defect_type]

            defect_no = None
            order_no = None
            defect_reused = False
            saved: Dict[str, Any] = {}
            try:
                saved = self._guarded_tool("report_defect", {
                    "device_id": dev.get("id"), "defect_type": defect_type, "defect_level": level,
                    "image_url": image_url,
                    "description": vision.get("description", f"AI 全站巡检发现 {defect_cn(defect_type)}"),
                    "suggestion": suggestion,
                }, evidence={**vision, "defectType": defect_type})
                if saved.get("approvalRequired"):
                    findings.append({"device": dev, "defectType": defect_type, "level": level,
                                     "photo": image_url, "approvalRequired": True})
                    break
                if saved.get("error"):
                    raise RuntimeError(saved["error"])
                defect_no = saved.get("defectNo")
                defect_reused = bool(saved.get("duplicate"))
                session_memory.update(session_id, last_defect={
                    "id": saved.get("id"), "no": defect_no, "type": defect_type, "level": level,
                    "deviceId": dev.get("id"), "deviceName": name,
                    "description": vision.get("description", ""), "suggestion": suggestion,
                })
            except Exception as exc:  # noqa: BLE001
                self._record("InspectionSchedulerAgent", f"{name} 缺陷落库失败：{exc}")
            if level in ("SERIOUS", "CRITICAL") and not defect_reused and saved.get("id"):
                assignee = _default_assignee()
                try:
                    order = self._guarded_tool("create_work_order", {
                        "defect_id": saved.get("id"),
                        "device_id": dev.get("id"),
                        "title": f"{defect_cn(defect_type)}处理：{name}",
                        "content": suggestion, "assignee": assignee,
                        "priority": "HIGH" if level == "SERIOUS" else "URGENT",
                    })
                    if order.get("approvalRequired"):
                        order_no = None
                    elif order.get("error"):
                        raise RuntimeError(order["error"])
                    else:
                        order_no = order.get("orderNo")
                    session_memory.update(session_id, last_order={"no": order_no, "title": f"{defect_cn(defect_type)}处理：{name}", "assignee": assignee})
                except Exception:  # noqa: BLE001
                    order_no = None

            if defect_no and defect_reused:
                note = f"存在未闭环同类型缺陷，复用 {defect_no}，未重复登记/派工"
            elif defect_no:
                note = f"判定{level_cn(level)}缺陷，已登记 {defect_no}"
            else:
                note = "缺陷登记失败"
            if order_no:
                note += f"，自动开单 {order_no}"
            self._record("InspectionSchedulerAgent", f"巡检 {name}（{idx}/{total}）：发现{defect_cn(defect_type)}，{note}",
                         "batch_inspect", {"device": code, "photo": image_url},
                         {"type": defect_type, "level": level, "defect": defect_no,
                          "order": order_no, "duplicate": defect_reused})
            findings.append({"device": dev, "defectType": defect_type, "level": level,
                             "defectNo": defect_no, "orderNo": order_no, "suggestion": suggestion,
                             "photo": image_url, "defectReused": defect_reused})

        if self.pending_approval:
            return self._response(
                session_id,
                self.pending_approval["summary"] + "\n全站巡检已在首个待审批写入处暂停，审批前不会登记缺陷或派工。")

        report = self._compose_report(devices, findings, normal)
        self._record("DiagnosisAgent", "汇总全站巡检结果，生成值班巡检报告", "compose_report",
                     {"total": total, "findings": len(findings)})
        # 巡检结果归档为真实巡检任务（执行人 = 巡检 Agent）：缺陷关联任务、顺延巡检周期，
        # 「巡检任务」页可见 AI 留痕——AI 执行与人工巡检同账可考核
        archived = 0
        try:
            items = [{
                "deviceId": (f.get("device") or {}).get("id"),
                "photo": f.get("photo"),
                "defectNo": f.get("defectNo"),
                "result": ("未发现明显缺陷" if f.get("defectType") == "NORMAL"
                           else f"发现{defect_cn(str(f.get('defectType')))}，已登记 {f.get('defectNo') or '（登记失败）'}"
                                + (f"，自动开单 {f.get('orderNo')}" if f.get("orderNo") else "")),
            } for f in findings]
            archive = java_client.agent_patrol(items, summary=f"AI 全站巡检 {time.strftime('%Y-%m-%d %H:%M')}")
            archived = int(archive.get("archived") or 0)
            self._record("InspectionSchedulerAgent", f"巡检结果已归档为 {archived} 条巡检任务（执行人：巡检 Agent）",
                         "patrol_archive", {"archived": archived})
        except Exception as exc:  # noqa: BLE001 - 归档失败不影响巡检结论输出
            self._record("InspectionSchedulerAgent", f"巡检任务归档失败（业务后端未升级或不可达）：{exc}",
                         "patrol_archive", {"archived": 0})
        # 全站巡检发现写入会话记忆，支持「刚才巡检结果怎么样」追问
        session_memory.update(session_id, findings=[
            {"device": {"deviceName": (f.get("device") or {}).get("deviceName"),
                        "deviceCode": (f.get("device") or {}).get("deviceCode")},
             "defectType": f.get("defectType"), "level": f.get("level"),
             "defectNo": f.get("defectNo"), "orderNo": f.get("orderNo")}
            for f in findings])
        # 单据 chips：取最近一张自动工单（点击可跳转跟踪）
        last_order = next((f for f in reversed(findings) if f.get("orderNo")), None)
        last_defect = next((f for f in reversed(findings) if f.get("defectNo")), None)
        return self._response(session_id, report,
                              last_defect.get("defectNo") if last_defect else None,
                              last_order.get("orderNo") if last_order else None)

    def _compose_report(self, devices: List[Dict[str, Any]], findings: List[Dict[str, Any]], normal: int) -> str:
        """值班巡检报告：任务终点产物，含总体结论、缺陷明细与处置情况。"""
        from datetime import datetime

        total = len(devices)
        defect_items = [f for f in findings if f.get("defectType") != "NORMAL"]
        unverified = [f for f in defect_items if f.get("unverified")]
        verified = [f for f in defect_items if not f.get("unverified")]
        serious = [f for f in verified if f.get("level") in ("SERIOUS", "CRITICAL")]
        scores = [d.get("healthScore") for d in devices if d.get("healthScore") is not None]
        avg = round(sum(scores) / len(scores), 1) if scores else "-"
        now = datetime.now().strftime("%Y-%m-%d %H:%M")

        lines = [
            f"《全站巡检报告》  {now}",
            f"━━━━━━━━━━━━━━━━━━━━",
            f"巡检范围：{total} 台设备 · 正常 {normal} 台 · 发现缺陷 {len(verified)} 项（严重 {len(serious)}）"
            f" · 演示线索 {len(unverified)} 项（未落库）· 全站平均健康度 {avg}",
        ]
        if defect_items:
            lines.append("缺陷明细：")
            for f in defect_items:
                dev = f.get("device") or {}
                item = f"- {dev.get('deviceName')}（{dev.get('deviceCode')}）：{defect_cn(str(f.get('defectType')))}（{level_cn(str(f.get('level', 'GENERAL')))}）"
                if f.get("defectNo"):
                    item += f" · 缺陷 {f['defectNo']}"
                    if f.get("defectReused"):
                        item += "（复用未闭环缺陷，未重复登记）"
                elif f.get("unverified"):
                    item += "（演示线索，未落库）"
                if f.get("orderNo"):
                    item += f" · 工单 {f['orderNo']}"
                lines.append(item)
            closed = sum(1 for f in findings if f.get("orderNo"))
            lines.append(f"处置情况：{closed} 项严重缺陷已自动生成工单派发，建议 48 小时内完成整改并复检。")
            if unverified:
                lines.append(f"注意：{len(unverified)} 项来自演示图集/健康度线索，未接入现场照片，未登记缺陷、未开单。")
        else:
            lines.append("全部设备运行正常，未发现缺陷，按周期保持例行巡检即可。")
        risk = min((d for d in devices if d.get("healthScore") is not None),
                   key=lambda d: d.get("healthScore"), default=None)
        if risk is not None:
            lines.append(f"风险提示：{risk.get('deviceName')}（{risk.get('deviceCode')}）健康度 {risk.get('healthScore')} 为全站最低，建议纳入重点关注。")
        if any("/api/demo/" in str(f.get("photo") or "") for f in findings):
            lines.append("数据说明：本次巡检使用了演示图集/健康度线索，不是现场实拍；"
                         "生产环境须关闭 DEMO_AUTO_DEFECTS，并以真实照片与传感器数据为准。")
        return "\n".join(lines)


    def _kb_flow(self, session_id: str, message: str) -> ChatResponse:
        hits, rewrote = knowledge_base.search_with_rewrite(message, top_k=3)
        if rewrote:
            self._record("DiagnosisAgent", "首次检索无结果，自动改写关键词重试", "query_rewrite",
                         {"query": message}, "改写后重试")
        self._record("DiagnosisAgent", "检索电力运维规程知识库（混合检索：BM25 + 向量语义）", "kb_search",
                     {"query": message}, [h["title"] for h in hits])
        return self._response(session_id, self._compose_answer(message, hits))

    def _device_flow(self, session_id: str, message: str) -> ChatResponse:
        devices = []
        try:
            devices = java_client.query_devices()
        except Exception:  # noqa: BLE001
            pass
        self._record("InspectionSchedulerAgent", "查询设备台账", "device_query",
                     {"message": message}, f"共 {len(devices)} 台设备")
        if not devices:
            return self._response(session_id, "设备台账暂无法读取（业务后端可能未启动），请稍后重试。")
        total = len(devices)
        running = sum(1 for d in devices if str(d.get("status")) == "RUNNING")
        scores = [d.get("healthScore") for d in devices if d.get("healthScore") is not None]
        avg = round(sum(scores) / len(scores), 1) if scores else "-"
        worst = min((d for d in devices if d.get("healthScore") is not None),
                    key=lambda d: d.get("healthScore"), default=None)
        head = f"设备台账共 {total} 台，运行中 {running} 台，平均健康度 {avg}。"
        focus = ""
        if worst is not None and total > 0:
            focus = f"\n需重点关注：{worst.get('deviceName')}（{worst.get('deviceCode')}），健康度 {worst.get('healthScore')}，为全站最低。"
        lines = [f"- {d.get('deviceName')}（{d.get('deviceCode')}）健康度 {d.get('healthScore')} · {device_status_cn(str(d.get('status', '')))}"
                 for d in devices[:10]]
        if total > 10:
            lines.append(f"…（其余 {total - 10} 台从略）")
        return self._response(session_id, head + focus + "\n" + "\n".join(lines))

    def _workorder_flow(self, session_id: str, message: str) -> ChatResponse:
        orders = []
        try:
            orders = java_client.list_work_orders()
        except Exception:  # noqa: BLE001
            pass
        self._record("WorkOrderAgent", "查询当前工单列表", "workorder_list",
                     {}, f"共 {len(orders)} 条工单")
        if not orders:
            return self._response(session_id, "当前暂无在办工单，全部缺陷均已闭环或尚未产生。")
        open_orders = [o for o in orders if str(o.get("status")) != "CLOSED"]
        pending = sum(1 for o in orders if str(o.get("status")) == "CREATED")
        handling = sum(1 for o in orders if str(o.get("status")) in ("ASSIGNED", "HANDLING", "ACCEPTING"))
        head = (f"当前共 {len(orders)} 张工单：待派发 {pending} 张、流转中 {handling} 张、"
                f"已闭环 {len(orders) - pending - handling} 张。")
        if open_orders:
            urgent = [o for o in open_orders if str(o.get("priority")) in ("HIGH", "URGENT")]
            if urgent:
                u = urgent[0]
                head += f"\n需优先跟进：{u.get('orderNo')}（{priority_cn(str(u.get('priority', 'MIDDLE')))}优先级）。"
        lines = [f"- {o.get('orderNo')} {o.get('title')}【{order_status_cn(str(o.get('status', '')))}】"
                 f"处理人:{o.get('assignee') or '待派发'} 优先级:{priority_cn(str(o.get('priority', 'MIDDLE')))}"
                 for o in orders[:10]]
        if len(orders) > 10:
            lines.append(f"…（其余 {len(orders) - 10} 张从略）")
        return self._response(session_id, head + "\n" + "\n".join(lines))

    def _defect_flow(self, session_id: str, message: str, device_id: Optional[int]) -> ChatResponse:
        device = _resolve_device(message, device_id)
        image_url = _extract_url(message) or self.image_url or _demo_image_url(None, device)
        if _is_thermal(message, image_url):
            return self._thermal_flow(session_id, image_url, device)
        result, defect_no, order_no, order_detail = self._detect_and_diagnose(
            image_url, device, meter_mode=bool(_METER_RE.search(message)))
        if self.pending_approval:
            return self._response(session_id, self.pending_approval["summary"])
        return self._response(session_id, self._summarize_defect(device, result, defect_no, order_no, order_detail),
                              defect_no, order_no)

    def _inspect_flow(self, session_id: str, message: str, device_id: Optional[int]) -> ChatResponse:
        device = _resolve_device(message, device_id)
        image_url = _extract_url(message) or self.image_url or _demo_image_url(None, device)
        if _is_thermal(message, image_url):
            return self._thermal_flow(session_id, image_url, device)
        result, defect_no, order_no, order_detail = self._detect_and_diagnose(image_url, device)
        if self.pending_approval:
            return self._response(session_id, self.pending_approval["summary"])
        return self._response(session_id, self._summarize_defect(device, result, defect_no, order_no, order_detail),
                              defect_no, order_no)

    def _thermal_flow(self, session_id: str, image_url: str,
                      device: Optional[Dict[str, Any]]) -> ChatResponse:
        """红外测温流：热点分析 + 规程判据分级（辅助定位，不自动落库）。"""
        result = analyze_thermal(image_url)
        self._record("DefectDetectionAgent", "调用红外测温热点分析工具（相对温差判据）",
                     "thermal_analyze", {"imageUrl": image_url}, result)
        if not result.get("ok"):
            return self._response(session_id, f"红外图分析失败：{result.get('description', '图片不可读取')}")
        who = ""
        if device:
            who = f"{device.get('deviceName', '')}（{device.get('deviceCode', '')}）"
        level_hint = {"NORMAL_THERMAL": "正常", "NOTICE_THERMAL": "一般", "WARN_THERMAL": "严重",
                      "SERIOUS_THERMAL": "危急"}.get(str(result.get("severity")), "待复核")
        lines = [
            f"{who + '红外测温分析：' if who else '红外测温分析：'}{result.get('description')}",
            f"预分级：{level_hint}。处置建议：{result.get('advice')}",
            "说明：以上为伪彩归一化判据的辅助定位结果，绝对温度与定级请对照色标人工复核。",
        ]
        return self._response(session_id, "\n".join(lines))

    # ---------------- 内部能力 ----------------

    def _guarded_tool(self, name: str, args: Dict[str, Any],
                      evidence: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        """规则流程与 ReAct 共用同一权限、证据和审批闸门，禁止旁路写库。"""
        if not self.run_id:
            self.run_id = get_task_store().create_run(
                self.session_id, current_actor(), self.execution_mode)
        self.task_status = "RUNNING"
        loop = ReactLoop(self)
        if name == "report_defect" and args.get("device_id"):
            # 设备由编排层从真实台账解析，属于已核验事实，不是模型猜测。
            loop.known_device_ids.add(int(args["device_id"]))
        if evidence is not None and args.get("image_url"):
            loop.vision_evidence[str(args["image_url"])] = evidence
        result = loop._run_tool(name, args)
        return result if isinstance(result, dict) else {"result": result}

    def _detect_and_diagnose(self, image_url: str, device: Optional[Dict[str, Any]],
                             meter_mode: bool = False
                             ) -> Tuple[Dict[str, Any], Optional[str], Optional[str], Optional[Dict[str, Any]]]:
        """缺陷识别 → 诊断 → 落库 → （必要时）开单，返回 (结果, 缺陷编号, 工单编号, 工单详情)。

        meter_mode 为显式读表/OCR 意图时走仪表读数通道；一般巡检统一走
        缺陷检测链（YOLO / 多模态 / 演示兜底），仪表异常同样由检测模型判出。
        """
        if meter_mode:
            vision = read_meter(image_url)
            defect_type = "READING_ANOMALY" if vision.get("anomaly") else "NORMAL"
        else:
            vision = detect_defect(image_url)
            defect_type = vision.get("defectType") or "NORMAL"
        self._record("DefectDetectionAgent", "调用缺陷识别 / 仪表 OCR 工具",
                     "vision_detect", {"imageUrl": image_url}, vision)

        demo_image = "/api/demo/" in (image_url or "")
        if defect_type != "NORMAL" and demo_image and not get_settings().demo_auto_defects:
            self._record("DefectDetectionAgent",
                         "演示图集线索，未接入现场照片；按生产策略禁止自动登记缺陷")
            return ({**vision, "defectType": defect_type, "defectLevel": "NONE",
                     "unverified": True,
                     "suggestion": "当前仅为演示图集/健康度线索，不能作为现场缺陷认定。"
                                   "请上传真实巡检照片或由持证人员现场复核后人工登记。"},
                    None, None, None)

        if defect_type == "NORMAL":
            self._record("DiagnosisAgent", "未发现明显缺陷，无需处置")
            return ({**vision, "defectType": "NORMAL", "defectLevel": "NONE",
                     "suggestion": "本次未发现明显缺陷，运行状态正常，按周期继续巡检。"}, None, None, None)

        # 诊断 Agent：RAG 检索处置规程（使用中文检索意图）
        level = _LEVEL_MAP.get(defect_type, "GENERAL")
        query = _KIND_QUERY.get(defect_type, f"{defect_type} 处置")
        hits = knowledge_base.search(query, top_k=2)
        suggestion = _first_sentences(hits[0]["content"]) if hits else "请按规程停机检查并复核"
        self._record("DiagnosisAgent", "检索规程给出处置建议", "kb_search",
                     {"query": query}, [h["title"] for h in hits])

        # 缺陷识别 Agent：落库（后端按“同设备+同类型+未闭环”幂等复用，避免重复巡检生成重复缺陷）
        defect_id = None
        defect_no = None
        defect_reused = False
        defect_error = None
        try:
            saved = self._guarded_tool("report_defect", {
                "device_id": (device or {}).get("id"),
                "defect_type": defect_type,
                "defect_level": level,
                "image_url": image_url,
                "description": vision.get("description", f"AI 识别到 {defect_type}"),
                "suggestion": suggestion,
            }, evidence={**vision, "defectType": defect_type})
            if saved.get("approvalRequired"):
                return ({**vision, "defectType": defect_type, "defectLevel": level,
                         "suggestion": suggestion, "approvalRequired": True}, None, None, None)
            if saved.get("error"):
                raise RuntimeError(saved["error"])
            defect_id = saved.get("id")
            defect_no = saved.get("defectNo")
            defect_reused = bool(saved.get("duplicate"))
            session_memory.update(self.session_id, last_defect={
                "id": defect_id, "no": defect_no, "type": defect_type, "level": level,
                "deviceId": (device or {}).get("id"),
                "deviceName": (device or {}).get("deviceName"),
                "description": vision.get("description", ""), "suggestion": suggestion,
            })
            self._record("DefectDetectionAgent",
                         "复用同设备同类型的未闭环缺陷，未重复登记" if defect_reused
                         else "缺陷已上报至业务系统",
                         "defect_report", {"defectType": defect_type,
                                           "duplicate": defect_reused}, defect_no)
        except Exception as exc:  # noqa: BLE001
            # 显式暴露失败原因，而不是伪装成「已上报」
            defect_error = str(exc)
            self._record("DefectDetectionAgent", f"缺陷落库失败：{exc}")

        # 工单 Agent：严重及以上缺陷自动开单；复用既有缺陷时不重复派工
        order_no = None
        if level in ("SERIOUS", "CRITICAL") and not defect_reused and defect_id is not None:
            assignee = _default_assignee()
            try:
                order = self._guarded_tool("create_work_order", {
                    "defect_id": defect_id,
                    "device_id": (device or {}).get("id"),
                    "title": f"{defect_cn(defect_type)}处理：{(device or {}).get('deviceName', '相关设备')}",
                    "content": suggestion,
                    "assignee": assignee,
                    "priority": "HIGH" if level == "SERIOUS" else "URGENT",
                })
                if order.get("approvalRequired"):
                    order_no = None
                elif order.get("error"):
                    raise RuntimeError(order["error"])
                else:
                    order_no = order.get("orderNo")
                session_memory.update(self.session_id, last_order={"no": order_no, "title": f"{defect_cn(defect_type)}处理", "assignee": assignee})
                self._record("WorkOrderAgent", "严重缺陷自动生成工单", "workorder_create",
                             {"defectType": defect_type}, order_no)
            except Exception as exc:  # noqa: BLE001
                self._record("WorkOrderAgent", f"工单生成失败：{exc}")

        result = {**vision, "defectType": defect_type, "defectLevel": level,
                  "suggestion": suggestion, "defectReused": defect_reused,
                  "defectError": defect_error, "demoImage": demo_image}
        order_detail = None
        if order_no:
            order_detail = {"assignee": assignee}
        return result, defect_no, order_no, order_detail

    def _summarize_defect(self, device: Optional[Dict[str, Any]],
                          result: Dict[str, Any],
                          defect_no: Optional[str] = None,
                          order_no: Optional[str] = None,
                          order: Optional[Dict[str, Any]] = None) -> str:
        """值班员口吻的巡检汇报：编织设备台账与单据编号等真实细节，不用条目模板。"""
        if llm_client.available:
            prompt = DIAGNOSIS_PROMPT.format(
                device=(device or {}).get("deviceName", "未知设备"),
                defect=result.get("defectType"),
                level=result.get("defectLevel"),
                suggestion=result.get("suggestion"),
            )
            text = llm_client.chat(self._llm_messages(prompt))
            if text:
                return text

        name = (device or {}).get("deviceName")
        code = (device or {}).get("deviceCode")
        who = f"{name}（{code}）" if name and code else (name or "现场设备")

        if result.get("unverified"):
            dtype = defect_cn(str(result.get('defectType')))
            return (f"{who}：识别到{dtype}线索，"
                    "但当前使用演示图集/健康度线索，未接入现场实拍照片，系统未登记缺陷、未生成工单。"
                    "请上传真实巡检照片或由持证人员现场复核后人工确认。")

        if result.get("defectType") == "NORMAL":
            head = f"{who}例行巡检完成，未发现明显缺陷。" if name else "本轮巡检完成，未发现明显缺陷。"
            health = (device or {}).get("healthScore")
            cycle = (device or {}).get("inspectCycleDays")
            tail = ""
            if health is not None:
                tail += f"设备当前健康度 {health}，"
            if cycle:
                tail += f"建议按 {cycle} 天周期保持例行巡检。"
            return head + (tail or "运行状态正常，请继续保持关注。")

        dtype = defect_cn(str(result.get("defectType")))
        level = level_cn(str(result.get("defectLevel")))
        conf = result.get("confidence", 0.9)
        lines: List[str] = []
        # 仪表读数异常时给出真实读数与阈值，比「识别到异常」可信得多
        if str(result.get("defectType")) == "READING_ANOMALY" and result.get("reading") is not None:
            rng = result.get("normalRange") or [0, 400]
            lines.append(f"巡检发现{who}仪表读数异常：当前 {result.get('reading')} {result.get('unit', 'A')}，"
                         f"超出正常范围 {rng[0]}–{rng[1]} {result.get('unit', 'A')}，判定为{level}缺陷（置信度 {conf}）。")
        else:
            lines.append(f"巡检发现{who}存在{dtype}情况，判定为{level}缺陷（置信度 {conf}）。")
        if (device or {}).get("location"):
            lines[0] += f"位置：{(device or {}).get('location')}。"
        lines.append(f"处置建议：{result.get('suggestion')}")
        if defect_no:
            if result.get("defectReused"):
                tail = f"检测到同设备同类型未闭环缺陷 {defect_no}，本次巡检复用原单，未重复登记"
            else:
                tail = f"已登记缺陷 {defect_no}"
            if order_no:
                assignee = (order or {}).get("assignee") or _default_assignee()
                tail += f"，并已生成维修工单 {order_no} 派发{assignee}处理"
            lines.append(tail + "。")
        else:
            lines.append(f"缺陷未登记：{result.get('defectError') or '请确认设备定位与业务系统连接后重试'}。")
        if result.get("demoImage"):
            lines.append("数据说明：本次使用演示图集/健康度线索（source=DEMO），不是现场实拍，"
                         "不能作为真实缺陷认定；生产环境已默认禁止此类自动落库。")
        return "\n".join(lines)

    def _compose_answer(self, message: str, hits: List[Dict[str, Any]]) -> str:
        if llm_client.available and hits:
            context = "\n".join(h["content"] for h in hits)
            text = llm_client.chat(self._llm_messages(
                f"依据以下电力运维规程回答用户问题：{message}\n规程：{context}"))
            if text:
                return text
        if not hits:
            return "知识库中未检索到相关规程，请补充资料或人工确认。"
        # 规程问答：只基于检索片段回答，并显式给出版本与原文出处。
        lines = []
        for h in hits[:2]:
            lines.append(f"依据《{h['title']}》：{_first_sentences(h['content'])}")
            citation = f"来源：{h.get('publisher') or '未登记来源'}"
            if h.get("version"):
                citation += f"｜{h['version']}"
            if h.get("reviewRequired"):
                citation += "｜项目整理，须由校内运维人员复核"
            if h.get("sourceUrl"):
                citation += f"｜原文：{h['sourceUrl']}"
            lines.append(citation)
        return "\n".join(lines)


class Orchestrator:
    """编排入口（无状态）：每次调用创建独立的 `_AgentSession`。"""

    def run(self, req: ChatRequest, on_event=None, on_delta=None) -> ChatResponse:
        return _AgentSession(on_event=on_event, on_delta=on_delta).run(req)


orchestrator = Orchestrator()