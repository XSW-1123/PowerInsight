"""红外测温热点分析工具（确定性 CV，无需模型与密钥）。

依据《红外测温与过热缺陷判定》规程的「相对温差判据」做伪彩热图分析：
1. 把伪彩（JET/铁红等）按「红热蓝冷」映射为归一化温度代理；
2. 取最热区域（分位数阈值 + 连通域），计算热点-背景相对温差（归一化）；
3. 按判据分级并给出处置建议（一般 / 严重 24h / 危急立即）。

如实声明：归一化判据面向伪彩图，绝对温度需读取色标后人工复核——
工具输出定位为「辅助定位 + 预分级」，与规程的「AI 辅助、人工复核定级」一致。
"""
import base64
import logging
from typing import Any, Dict, Optional

import cv2
import httpx
import numpy as np

from app.config import get_settings

logger = logging.getLogger(__name__)

_client = httpx.Client(timeout=20)

# 归一化相对温差分级（对应规程判据：一般 / 严重24h / 危急立即）
_SEVERITY = [
    ("SERIOUS_THERMAL", 0.42, "疑似危急过热：应立即安排停电处理"),
    ("WARN_THERMAL", 0.28, "疑似严重过热：24 小时内安排处理，处理前降负荷并加强监视"),
    ("NOTICE_THERMAL", 0.16, "温升异常：纳入计划处理，加密复测"),
]


def _load_image_bgr(image_url: str) -> Optional[np.ndarray]:
    from app.tools.vision import _absolute_url

    url = _absolute_url(image_url, get_settings().java_api_base)
    if not url or not url.startswith(("http://", "https://", "data:")):
        return None
    try:
        if url.startswith("data:"):
            buf = np.frombuffer(base64.b64decode(url.split(",", 1)[1]), np.uint8)
            return cv2.imdecode(buf, cv2.IMREAD_COLOR)
        resp = _client.get(url)
        resp.raise_for_status()
        arr = np.frombuffer(resp.content, np.uint8)
        return cv2.imdecode(arr, cv2.IMREAD_COLOR)
    except Exception as exc:  # noqa: BLE001
        logger.warning("红外图读取失败 %s: %s", image_url, exc)
        return None


def _temp_proxy(img: np.ndarray) -> np.ndarray:
    """把图像映射为归一化「温度代理」热场（0 冷 → 1 热）。

    - 灰度/低饱和：直接用亮度（白热伪彩）；
    - 高饱和伪彩（JET/铁红系）：红端热、蓝端冷，用 (R-B) 与亮度加权排序。
    """
    hsv = cv2.cvtColor(img, cv2.COLOR_BGR2HSV)
    sat_mean = float(hsv[..., 1].mean())
    if sat_mean < 45:
        proxy = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY).astype(np.float32)
    else:
        b, g, r = [c.astype(np.float32) for c in cv2.split(img)]
        proxy = 0.6 * (r - b) + 0.4 * cv2.cvtColor(img, cv2.COLOR_BGR2GRAY).astype(np.float32)
    lo, hi = float(proxy.min()), float(proxy.max())
    if hi - lo < 1e-6:
        return np.zeros_like(proxy)
    return (proxy - lo) / (hi - lo)


def analyze_thermal(image_url: str) -> Dict[str, Any]:
    """红外伪彩图热点分析：定位最热区域并按规程判据预分级。"""
    img = _load_image_bgr(image_url)
    if img is None:
        return {"simulated": False, "detectType": "THERMAL", "ok": False,
                "description": "红外图读取失败，请确认地址可访问"}

    proxy = _temp_proxy(img)
    h, w = proxy.shape
    hot_mask = (proxy >= np.quantile(proxy, 0.985)).astype(np.uint8)
    n, _, stats, _ = cv2.connectedComponentsWithStats(hot_mask, 8)
    if n > 1:
        largest = 1 + int(np.argmax(stats[1:, cv2.CC_STAT_AREA]))
        x, y, bw, bh = (int(stats[largest, i]) for i in range(4))
        hot_val = float(proxy[y:y + bh, x:x + bw].mean())
    else:
        x, y, bw, bh, hot_val = w // 2, h // 2, 10, 10, float(proxy.max())
    cold_val = float(np.quantile(proxy, 0.35))
    delta = max(0.0, hot_val - cold_val)

    severity, advice = "NORMAL_THERMAL", "未发现显著热点，按周期保持例行红外精测。"
    for name, threshold, hint in _SEVERITY:
        if delta >= threshold:
            severity, advice = name, hint
            break

    return {
        "simulated": False,
        "detectType": "THERMAL",
        "ok": True,
        "hotspot": {"bbox": [x, y, x + bw, y + bh],
                    "hotLevel": round(hot_val, 3), "coldLevel": round(cold_val, 3)},
        "relativeDelta": round(delta, 3),
        "severity": severity,
        "advice": advice,
        "description": (f"热点位于 ({x},{y})~({x + bw},{y + bh})，归一化相对温差 {delta:.2f}。"
                        "绝对温度请对照色标人工复核。"),
    }
