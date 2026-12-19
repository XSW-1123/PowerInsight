# -*- coding: utf-8 -*-
"""YOLOv8 缺陷检测推理服务（独立微服务）。

职责：接收图片（URL / multipart 上传 / base64 data URL），输出
- 结构化检测结果（类别映射为系统缺陷枚举 + 置信度 + 框坐标）；
- **取证标注图**（在原图上画出检测框与标签，存 evidence/ 并返回可访问 URL），
  落实「执行证据沉淀」——AI 的每一次判定都有可视证据可复核。

运行：
    pip install -r requirements.txt
    python app/service.py          # 默认 0.0.0.0:8501

ai-service 在配置 DEFECT_MODEL_ENABLED=true / DEFECT_MODEL_URL 后优先调用本服务。
"""
import base64
import logging
import os
import time
import uuid
from pathlib import Path

import cv2
import httpx
import numpy as np
from fastapi import FastAPI, File, Form, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger(__name__)

ROOT = Path(__file__).resolve().parents[1]
EVIDENCE_DIR = ROOT / "evidence"
EVIDENCE_DIR.mkdir(exist_ok=True)

# 模型类别 → 系统缺陷枚举（与 scripts/make_dataset.py::CLASS_TO_ENUM 一致）
CLASS_TO_ENUM = {
    "rust": "RUST",
    "oil_leak": "OIL_LEAK",
    "switch_misplace": "SWITCH_MISPLACE",
    "meter_anomaly": "READING_ANOMALY",
}
LABEL_CN = {
    "RUST": "外壳锈蚀",
    "OIL_LEAK": "渗油漏油",
    "SWITCH_MISPLACE": "开关/刀闸位置异常",
    "READING_ANOMALY": "仪表读数异常",
}

SELF_BASE_URL = os.getenv("SELF_BASE_URL", "http://127.0.0.1:8501").rstrip("/")
JAVA_API_BASE = os.getenv("JAVA_API_BASE", "http://localhost:8080/api").rstrip("/")

app = FastAPI(title="配电设备缺陷检测推理服务", version="1.0.0")
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])
app.mount("/evidence", StaticFiles(directory=str(EVIDENCE_DIR)), name="evidence")

_model = None
_device = "cpu"


def _load_model():
    global _model, _device
    if _model is not None:
        return _model
    import torch
    from ultralytics import YOLO

    weights = ROOT / "weights" / "best.pt"
    if not weights.exists():
        raise RuntimeError("未找到微调权重 weights/best.pt，请先运行 scripts/train.py")
    _device = "cuda:0" if torch.cuda.is_available() else "cpu"
    _model = YOLO(str(weights))
    logger.info("模型加载完成（%s）", _device)
    return _model


def _absolute_url(image_url: str, api_base: str) -> str:
    """相对路径归一：/api/ 开头的路径去掉 base 尾部 /api 再拼，避免 /api/api/。"""
    url = (image_url or "").strip()
    if not url or url.startswith(("http://", "https://", "data:")):
        return url
    if url.startswith("/api/"):
        root = api_base[:-4] if api_base.endswith("/api") else api_base
        return f"{root}{url}"
    return f"{api_base}{url if url.startswith('/') else '/' + url}"


def _load_image_bgr(image_url: str) -> np.ndarray:
    """URL / data URL / 相对路径（按业务后端拼接）统一读取为 BGR 图像。"""
    url = _absolute_url(image_url, JAVA_API_BASE)
    if not url or not url.startswith(("http://", "https://", "data:")):
        raise ValueError(f"图片地址不可用：{image_url}")
    if url.startswith("data:"):
        b64 = url.split(",", 1)[1]
        buf = np.frombuffer(base64.b64decode(b64), np.uint8)
        return cv2.imdecode(buf, cv2.IMREAD_COLOR)
    resp = httpx.get(url, timeout=20)
    resp.raise_for_status()
    buf = np.frombuffer(resp.content, np.uint8)
    img = cv2.imdecode(buf, cv2.IMREAD_COLOR)
    if img is None:
        raise ValueError("图片解码失败")
    return img


def _annotate(img: np.ndarray, detections) -> np.ndarray:
    """取证标注图：检测框 + 类别 + 置信度。"""
    for det in detections:
        x1, y1, x2, y2 = det["bbox"]
        label = f"{LABEL_CN.get(det['defectType'], det['defectType'])} {det['confidence']:.2f}"
        cv2.rectangle(img, (x1, y1), (x2, y2), (60, 60, 230), 2)
        ty = y1 - 8 if y1 > 24 else y2 + 18
        cv2.putText(img, label, (x1, ty), cv2.FONT_HERSHEY_SIMPLEX, 0.55, (60, 60, 230), 2)
    return img


class PredictRequest(BaseModel):
    imageUrl: str
    conf: float = 0.35


@app.get("/health")
def health():
    ready = (ROOT / "weights" / "best.pt").exists()
    return {"status": "UP", "model": "yolov8n-finetuned", "weightsReady": ready,
            "classes": list(CLASS_TO_ENUM.values())}


@app.post("/predict")
def predict(req: PredictRequest):
    """缺陷检测：返回结构化结果 + 取证标注图 URL。"""
    t0 = time.perf_counter()
    model = _load_model()
    img = _load_image_bgr(req.imageUrl)
    res = model.predict(img, conf=req.conf, device=_device, verbose=False)[0]

    detections = []
    for box in res.boxes:
        cls_name = res.names[int(box.cls)]
        enum = CLASS_TO_ENUM.get(cls_name)
        if enum is None:
            continue
        x1, y1, x2, y2 = [int(v) for v in box.xyxy[0].tolist()]
        detections.append({
            "defectType": enum,
            "confidence": round(float(box.conf), 3),
            "bbox": [x1, y1, x2, y2],
        })
    detections.sort(key=lambda d: d["confidence"], reverse=True)

    top = detections[0] if detections else None
    payload = {
        "simulated": False,
        "engine": "yolov8-finetuned",
        "defectType": top["defectType"] if top else "NORMAL",
        "confidence": top["confidence"] if top else 0.0,
        "description": (f"检测到疑似缺陷：{LABEL_CN[top['defectType']]}"
                        if top else "未检出明显缺陷"),
        "results": detections,
    }
    # 取证标注图（有检出才留证）
    if detections:
        name = f"{time.strftime('%Y%m%d')}-{uuid.uuid4().hex[:8]}.jpg"
        cv2.imwrite(str(EVIDENCE_DIR / name), _annotate(img.copy(), detections),
                    [cv2.IMWRITE_JPEG_QUALITY, 92])
        payload["evidenceUrl"] = f"{SELF_BASE_URL}/evidence/{name}"
    payload["costMs"] = int((time.perf_counter() - t0) * 1000)
    return payload


@app.post("/predict/upload")
async def predict_upload(file: UploadFile = File(...), conf: float = Form(0.35)):
    """multipart 直传图片检测（前端/移动端巡检拍照场景）。"""
    content = await file.read()
    buf = np.frombuffer(content, np.uint8)
    img = cv2.imdecode(buf, cv2.IMREAD_COLOR)
    if img is None:
        return {"error": "图片解码失败"}
    model = _load_model()
    res = model.predict(img, conf=conf, device=_device, verbose=False)[0]
    detections = []
    for box in res.boxes:
        enum = CLASS_TO_ENUM.get(res.names[int(box.cls)])
        if enum is None:
            continue
        x1, y1, x2, y2 = [int(v) for v in box.xyxy[0].tolist()]
        detections.append({"defectType": enum, "confidence": round(float(box.conf), 3),
                           "bbox": [x1, y1, x2, y2]})
    detections.sort(key=lambda d: d["confidence"], reverse=True)
    top = detections[0] if detections else None
    out = {"simulated": False, "engine": "yolov8-finetuned",
           "defectType": top["defectType"] if top else "NORMAL",
           "confidence": top["confidence"] if top else 0.0, "results": detections}
    if detections:
        name = f"{time.strftime('%Y%m%d')}-{uuid.uuid4().hex[:8]}.jpg"
        cv2.imwrite(str(EVIDENCE_DIR / name), _annotate(img.copy(), detections),
                    [cv2.IMWRITE_JPEG_QUALITY, 92])
        out["evidenceUrl"] = f"{SELF_BASE_URL}/evidence/{name}"
    return out


if __name__ == "__main__":
    import uvicorn

    uvicorn.run(app, host="0.0.0.0", port=int(os.getenv("DEFECT_SERVICE_PORT", "8501")))
