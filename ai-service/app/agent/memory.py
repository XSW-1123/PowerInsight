"""会话级执行记忆（Agent Memory）。

跨轮次保留本会话的关键执行产物（最近巡检的设备、登记的缺陷、生成的工单、
全站巡检发现列表），让「把刚才发现的缺陷开单」「刚才巡检结果怎么样」这类
追问可以被直接满足，而不需要用户重复设备信息。

设计：进程内 OrderedDict + 互斥锁，容量与 TTL 双重上限；重启即清空
（演示级取舍，答辩可讲「会话记忆，进程隔离」）。
"""
import threading
import time
from collections import OrderedDict
from typing import Dict, Optional

_MAX_SESSIONS = 200
_TTL_SECONDS = 2 * 3600

_lock = threading.Lock()
_sessions: "OrderedDict[str, Dict]" = OrderedDict()


def get(session_id: str) -> Dict:
    """读取会话记忆；不存在或已过期返回空 dict。"""
    with _lock:
        mem = _sessions.get(session_id)
        if not mem:
            return {}
        if time.time() - mem.get("updated_at", 0) > _TTL_SECONDS:
            _sessions.pop(session_id, None)
            return {}
        _sessions.move_to_end(session_id)
        return dict(mem)


def update(session_id: str, **fields) -> None:
    """合并更新会话记忆（None 值忽略）。"""
    if not session_id:
        return
    with _lock:
        mem = _sessions.get(session_id) or {}
        mem.update({k: v for k, v in fields.items() if v is not None})
        mem["updated_at"] = time.time()
        _sessions[session_id] = mem
        _sessions.move_to_end(session_id)
        while len(_sessions) > _MAX_SESSIONS:
            _sessions.popitem(last=False)


def clear(session_id: str) -> None:
    with _lock:
        _sessions.pop(session_id, None)
