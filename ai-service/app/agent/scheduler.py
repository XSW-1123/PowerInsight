"""定时自主巡检调度器（无人值守）。

配置 AUTONOMOUS_PATROL_ENABLED=true 后，Agent 按设定周期（默认 12 小时）
自主执行一次全站巡检：拆解任务 → 逐台分析 → 缺陷落库 → 自动开单 → 生成
值班报告 → 归档巡检任务。调度线程为守护线程，异常只记日志不中断服务；
执行结果可通过 GET /v1/agent/patrol/status 查询。

这是「7×24 无人值守巡检」叙事的落地：系统不依赖有人提问才工作。
"""
import logging
import threading
import time
from typing import Callable, Dict

logger = logging.getLogger(__name__)

_state: Dict = {
    "enabled": False, "intervalHours": 0.0, "lastRunAt": None,
    "lastRunMs": None, "lastReport": None, "runs": 0, "lastError": None,
}
_lock = threading.Lock()


def state() -> Dict:
    with _lock:
        return dict(_state)


def start_if_enabled(run_once: Callable[[], object], interval_hours: float,
                     initial_delay_min: float) -> bool:
    """按配置启动守护调度线程；未启用返回 False。"""
    if interval_hours <= 0:
        return False

    def loop() -> None:
        # 启动延迟：等待业务后端等依赖就绪
        time.sleep(max(initial_delay_min, 0.2) * 60)
        while True:
            t0 = time.perf_counter()
            try:
                resp = run_once()
                with _lock:
                    _state["runs"] = int(_state["runs"]) + 1
                    _state["lastRunAt"] = time.strftime("%Y-%m-%d %H:%M:%S")
                    _state["lastRunMs"] = int((time.perf_counter() - t0) * 1000)
                    _state["lastReport"] = (getattr(resp, "answer", None) or "")[:400]
                    _state["lastError"] = None
                logger.info("自主巡检完成：%.1fs", time.perf_counter() - t0)
            except Exception as exc:  # noqa: BLE001 - 调度永不中断服务
                with _lock:
                    _state["lastError"] = str(exc)[:200]
                logger.warning("自主巡检失败：%s", exc)
            time.sleep(interval_hours * 3600)

    thread = threading.Thread(target=loop, daemon=True, name="agent-patrol")
    thread.start()
    with _lock:
        _state["enabled"] = True
        _state["intervalHours"] = interval_hours
    logger.info("定时自主巡检已启用：每 %.1f 小时执行一次", interval_hours)
    return True
