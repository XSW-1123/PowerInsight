"""方法调用工具集：仪表 OCR 与设备缺陷识别。

三级工作模式（按优先级）：
1. 已配置本地 YOLOv8 推理服务 / 华为云 OCR → 调用专用模型；
2. 已配置大模型（多模态视觉模型）→ 用 LLM 视觉理解做缺陷判定与读数识别，
   并强制输出结构化 JSON；
3. 均未配置 → 启发式「演示模式」，保证 Demo 可离线跑通（结果标注 simulated）。

真实模式下图片内容以 base64 data URL 送入视觉模型，识别依据是图片本身，
而不是图片文件名中的关键词——这是与「演示模式」的本质区别。
"""
import base64
import json
import logging
import re
import time
from typing import Any, Dict, Optional

import httpx

from app.config import get_settings
from app.labels import defect_cn
from app.llm.client import llm_client

logger = logging.getLogger(__name__)

# 复用连接池（此前每次调用都新建 Client，浪费建连开销）
_client = httpx.Client(timeout=30)

# 上游缺陷检测服务（YOLOv8 推理）不可达时的快速失败 + 熔断策略：
# 连接超时独立设短（本地推理服务理应秒连），失败后在冷却期内跳过探测，
# 使巡检接口在推理服务未部署/临时不可用时仍保持毫秒级响应，而不是每次卡满超时。
_DEFECT_CONNECT_TIMEOUT = 1.0
_DEFECT_READ_TIMEOUT = 8.0
_DEFECT_COOLDOWN = 30.0
_defect_cooldown_until = 0.0

_DEFECT_KEYWORDS = {
    "RUST": ["rust", "锈", "锈蚀", "腐蚀"],
    "OIL_LEAK": ["oil", "漏油", "油渍", "渗油"],
    "SWITCH_MISPLACE": ["switch", "开关", "刀闸", "错位", "misplace"],
    "READING_ANOMALY": ["meter", "表", "读数", "reading", "仪表"],
}

_DEFECT_JSON_PROMPT = """你是电力配电房的设备缺陷识别专家。请仔细观察这张设备巡检照片，输出严格的 JSON（不要输出任何其他文字或代码块标记）：
{"defectType": "NORMAL|RUST|OIL_LEAK|SWITCH_MISPLACE|READING_ANOMALY", "confidence": 0~1, "description": "一句话客观描述画面内容与发现的异常", "suggestion": "一句话处置建议"}

判定标准：RUST 外壳/支架锈蚀；OIL_LEAK 渗油漏油油渍；SWITCH_MISPLACE 开关/刀闸位置异常或指示偏离；
READING_ANOMALY 仪表读数异常（过流/过压/三相不平衡）；NORMAL 无明显缺陷。置信度反映画面清晰度与判据充分性，不确定时调低。"""

_METER_JSON_PROMPT = """你是配电房仪表读数识别专家。请仔细观察这张仪表/电表照片，读出主要数值并输出严格的 JSON（不要输出任何其他文字）：
{"reading": 数值, "unit": "A|V|kW|℃ 等", "normalRange": [下限, 上限], "description": "一句话描述看到的仪表与读数"}


无法辨认数值时 reading 用 null。"""

_JSON_RE = re.compile(r"\{.*\}", re.S)


def _extract_json(text: Optional[str]) -> Optional[Dict[str, Any]]:
    """从模型输出中提取 JSON 对象（容错处理代码块围栏与前后缀文本）。"""
    if not text:
        return None
    m = _JSON_RE.search(text)
    if not m:
        return None
    try:
        data = json.loads(m.group(0))
        return data if isinstance(data, dict) else None
    except (json.JSONDecodeError, ValueError):
        return None


def _absolute_url(image_url: str, api_base: str) -> str:
    """相对路径 → 绝对地址。业务系统存的照片路径以 /api/ 开头（如 /api/demo/x.jpg），
    而 api_base 已含 /api 上下文，直接拼接会变成 /api/api/...，这里统一归一。"""
    url = (image_url or "").strip()
    if not url or url.startswith(("http://", "https://", "data:")):
        return url
    if url.startswith("/api/"):
        root = api_base[:-4] if api_base.endswith("/api") else api_base
        return f"{root}{url}"
    return f"{api_base}{url if url.startswith('/') else '/' + url}"


def _load_image_as_data_url(image_url: str) -> Optional[str]:
    """把图片地址统一读取为 base64 data URL，供多模态模型使用。

    支持：http(s) 绝对地址、data: 地址（原样返回）、相对路径
    （按业务后端拼接，如 /api/upload/files/xxx.jpg）。
    读取失败返回 None。
    """
    url = _absolute_url(image_url, get_settings().java_api_base)
    if not url.startswith(("http://", "https://")):
        return None
    try:
        resp = _client.get(url, timeout=20)
        resp.raise_for_status()
        mime = resp.headers.get("content-type", "image/jpeg").split(";")[0].strip() or "image/jpeg"
        if not mime.startswith("image/"):
            mime = "image/jpeg"
        b64 = base64.b64encode(resp.content).decode("ascii")
        return f"data:{mime};base64,{b64}"
    except Exception as exc:  # noqa: BLE001
        logger.warning("图片读取失败 %s: %s", image_url, exc)
        return None


def _vision_llm_available() -> bool:
    return llm_client.available


def _guess_type_from_url(image_url: str) -> Optional[str]:
    """演示模式专用：从图片地址关键词推断缺陷类型。"""
    low = image_url.lower()
    for dtype, kws in _DEFECT_KEYWORDS.items():
        if any(kw in low for kw in kws):
            return dtype
    return None


def detect_defect(image_url: str, hint: Optional[str] = None) -> Dict[str, Any]:
    """设备缺陷识别。

    hint 为调用方（如全站巡检）根据设备健康度给出的确定性线索，
    仅在演示模式（无 LLM / 无专用模型）下生效，用于让「低健康度设备被发现
    缺陷」的演示叙事成立；任何真实识别通道可用时 hint 自动失效。
    """
    settings = get_settings()

    # 1) 专用缺陷检测模型（YOLOv8 微调推理服务，真实模式）
    global _defect_cooldown_until
    if (settings.defect_enabled and settings.defect_url
            and time.time() >= _defect_cooldown_until):
        try:
            resp = _client.post(
                settings.defect_url, json={"imageUrl": image_url},
                timeout=httpx.Timeout(_DEFECT_READ_TIMEOUT, connect=_DEFECT_CONNECT_TIMEOUT),
            )
            resp.raise_for_status()
            data = resp.json()
            dtype = str(data.get("defectType", "NORMAL")).upper()
            if dtype not in _DEFECT_KEYWORDS and dtype != "NORMAL":
                dtype = "NORMAL"
            data["defectType"] = dtype
            return {"simulated": False, **data}
        except Exception as exc:  # noqa: BLE001
            _defect_cooldown_until = time.time() + _DEFECT_COOLDOWN
            logger.warning("缺陷检测服务调用失败，%.0fs 内暂不重试: %s",
                           _DEFECT_COOLDOWN, exc)

    # 2) 多模态大模型：识别依据是图片内容本身（真实模式）
    if _vision_llm_available():
        data_url = _load_image_as_data_url(image_url)
        if data_url:
            raw = llm_client.chat_vision(_DEFECT_JSON_PROMPT, data_url)
            data = _extract_json(raw)
            if data and data.get("defectType"):
                dtype = str(data["defectType"]).upper()
                if dtype not in _DEFECT_KEYWORDS and dtype != "NORMAL":
                    dtype = "NORMAL"
                try:
                    conf = max(0.0, min(1.0, float(data.get("confidence", 0.5))))
                except (TypeError, ValueError):
                    conf = 0.5
                out: Dict[str, Any] = {
                    "simulated": False,
                    "detectType": "DEFECT",
                    "defectType": dtype,
                    "confidence": round(conf, 2),
                    "description": str(data.get("description") or "").strip() or "视觉模型识别完成",
                }
                if dtype != "NORMAL" and data.get("suggestion"):
                    out["suggestion"] = str(data["suggestion"]).strip()
                return out

    # 3) 演示模式：URL 关键词（+健康度线索）
    dtype = _guess_type_from_url(image_url) or (hint if hint in _DEFECT_KEYWORDS else None)
    if dtype is None:
        # 演示模式下无法从图片判断缺陷时不臆造缺陷，避免对正常设备误报
        return {
            "simulated": True,
            "detectType": "DEFECT",
            "defectType": "NORMAL",
            "confidence": 0.0,
            "description": "未识别到明显缺陷（演示模式）",
        }
    return {
        "simulated": True,
        "detectType": "DEFECT",
        "defectType": dtype,
        "confidence": 0.93,
        "description": f"检测到疑似缺陷：{defect_cn(dtype)}（演示模式）",
    }


def read_meter(image_url: str) -> Dict[str, Any]:
    """仪表读数识别（OCR / 多模态视觉）。"""
    settings = get_settings()

    # 1) 华为云 OCR（真实签名调用，见 app/tools/huawei_ocr.py；填 AK/SK 即用）
    if settings.ocr_enabled and settings.ocr_endpoint:
        try:
            from app.tools import huawei_ocr
            data_url = _load_image_as_data_url(image_url)
            if data_url:
                raw_bytes = base64.b64decode(data_url.split(",", 1)[1])
                ocr = huawei_ocr.recognize_text(raw_bytes)
                reading = huawei_ocr.extract_meter_reading(ocr) if ocr else None
                if reading is not None:
                    rng = [0.0, 400.0]
                    return {
                        "simulated": False,
                        "detectType": "METER",
                        "engine": "huawei-ocr",
                        "reading": reading,
                        "unit": "A",
                        "normalRange": rng,
                        "anomaly": reading < rng[0] or reading > rng[1],
                        "confidence": 0.9,
                    }
        except Exception as exc:  # noqa: BLE001
            logger.warning("华为云 OCR 调用失败: %s", exc)

    # 2) 多模态大模型读表（真实模式）
    if _vision_llm_available():
        data_url = _load_image_as_data_url(image_url)
        if data_url:
            raw = llm_client.chat_vision(_METER_JSON_PROMPT, data_url)
            data = _extract_json(raw)
            if data and data.get("reading") is not None:
                try:
                    reading = float(data["reading"])
                except (TypeError, ValueError):
                    reading = None
                if reading is not None:
                    rng = data.get("normalRange") or [0, 400]
                    try:
                        rng = [float(rng[0]), float(rng[1])]
                    except (TypeError, ValueError, IndexError):
                        rng = [0.0, 400.0]
                    return {
                        "simulated": False,
                        "detectType": "METER",
                        "reading": reading,
                        "unit": str(data.get("unit") or "A"),
                        "normalRange": rng,
                        "anomaly": reading < rng[0] or reading > rng[1],
                        "confidence": 0.9,
                        "description": str(data.get("description") or "").strip() or None,
                    }

    # 3) 演示模式：优先从文件名中的「reading-<数值>」推断读数，否则取额定附近值，
    # 避免把设备序号（如 reading-1）误当读数而误报异常。
    m = re.search(r"reading[-_]?(\d{2,3}(?:\.\d+)?)", image_url)
    reading = float(m.group(1)) if m else 220.0
    return {
        "simulated": True,
        "detectType": "METER",
        "reading": reading,
        "unit": "A",
        "normalRange": [0, 400],
        "anomaly": reading < 10 or reading > 400,
        "confidence": 0.9,
    }
