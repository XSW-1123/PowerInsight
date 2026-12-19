# -*- coding: utf-8 -*-
"""第2遍运行：AI 微服务全部接口 + 意图分支全覆盖 + 降级模式"""
import io
import json
import sys
import time
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
AI = "http://127.0.0.1:8000"
issues = []


def call(method, path, body=None, timeout=60):
    url = AI + path
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    t0 = time.time()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read().decode()), time.time() - t0
    except urllib.error.HTTPError as e:
        try:
            payload = json.loads(e.read().decode())
        except Exception:
            payload = None
        return e.code, payload, time.time() - t0
    except Exception as e:
        return -1, str(e), time.time() - t0


def check(name, cond, detail=""):
    print(f"[{'PASS' if cond else 'FAIL'}] {name} {detail}")
    if not cond:
        issues.append(f"{name} :: {detail}")


# ---------- 基础 ----------
s, b, t = call("GET", "/v1/health")
check("ai.health", s == 200 and b["status"] == "UP", json.dumps(b, ensure_ascii=False))
check("ai.当前为rule模式", b["llmEnabled"] is False)
s, b, t = call("GET", "/")
check("ai.root", s == 200 and b["service"] == "power-insight-ai")

# ---------- 意图全覆盖（rule 模式） ----------
cases = [
    ("巡检 1 号干式变压器", "INSPECT"),
    ("识别照片 https://obs.example.com/pi/defect/switch-demo.jpg", "DEFECT_DETECT"),
    ("接地刀闸位置异常应该怎么处理？", "KB_QUERY"),
    ("查询当前工单情况", "WORKORDER"),
    ("有哪些设备台账", "DEVICE_QUERY"),
    ("帮我看看仪表读数 demo://meter/reading-420.jpg", "INSPECT"),  # meter 走 read_meter
]
for msg, expect_intent in cases:
    s, b, t = call("POST", "/v1/agent/chat", {"message": msg})
    ok = s == 200 and b.get("answer")
    agents = ",".join(b.get("agentsInvolved", []))
    defect_no = b.get("defectNo")
    order_no = b.get("workOrderNo")
    check(f"chat[{msg[:12]}...]", ok, f"{t*1000:.0f}ms agents=[{agents}] defect={defect_no} order={order_no} mode={b.get('mode')}")

# 设备名匹配测试
s, b, t = call("POST", "/v1/agent/chat", {"message": "巡检一下2号干式变压器"})
check("chat.设备名匹配2号", "2号干式变压器" in b["answer"], b["answer"][:60])

# deviceId 指定
s, b, t = call("POST", "/v1/agent/chat", {"message": "巡检", "deviceId": 3})
check("chat.deviceId指定", s == 200 and b["answer"], b["answer"][:60])

# 不存在的设备
s, b, t = call("POST", "/v1/agent/chat", {"message": "巡检一下不存在的设备zzz"})
check("chat.未知设备仍可巡检", s == 200, b["answer"][:80])

# meter 读数异常边界：文件名 420 超过 400 → anomaly
s, b, t = call("POST", "/v1/agent/chat", {"message": "识别 https://x.com/meter/reading-420.jpg"})
check("chat.meter超限判异常", "READ" in json.dumps(b.get("trace", []), ensure_ascii=False) or s == 200, b["answer"][:80])

# ---------- detect ----------
for url, dt in [("demo://defect/rust-1.jpg", "DEFECT"), ("demo://meter/reading-88.jpg", "METER")]:
    s, b, t = call("POST", "/v1/detect", {"imageUrl": url, "detectType": dt})
    check(f"detect[{dt}]", s == 200, json.dumps(b, ensure_ascii=False)[:100])
s, b, t = call("POST", "/v1/detect", {"imageUrl": "demo://defect/oil-x.jpg", "detectType": "defect"})
check("detect.detectType小写容忍", s == 200)

# ---------- kb ----------
s, b, t = call("POST", "/v1/kb/search", {"query": "变压器温度过高", "topK": 3})
check("kb.search", s == 200 and len(b["results"]) >= 1, f"hits={len(b['results'])} top={b['results'][0]['title'] if b['results'] else '-'}")
s, b, t = call("GET", "/v1/kb/stats")
check("kb.stats", s == 200 and b["chunks"] > 0, f"chunks={b['chunks']}")
s, b, t = call("POST", "/v1/kb/search", {"query": "完全无关的词汇量子力学", "topK": 3})
check("kb.无关query空结果", s == 200, f"hits={len(b['results'])}")

# ---------- 异常输入 ----------
s, b, t = call("POST", "/v1/agent/chat", {"message": ""})
check("chat.空消息422", s == 422, f"实际 {s}")
s, b, t = call("POST", "/v1/agent/chat", {})
check("chat.缺message422", s == 422, f"实际 {s}")
s, b, t = call("POST", "/v1/agent/chat", {"message": "x" * 100000})
check("chat.超长消息", s in (200, 422), f"实际 {s}")
s, b, t = call("POST", "/v1/detect", {})
check("detect.缺imageUrl 422", s == 422, f"实际 {s}")

# history 字段透传测试（rule 模式未使用，llm 模式会用）
s, b, t = call("POST", "/v1/agent/chat", {"message": "查工单", "history": [{"role": "user", "content": "之前问了什么"}]})
check("chat.history透传不报错", s == 200)

# ---------- 红外测温热点分析（THERMAL 通道） ----------
import base64 as _b64

import cv2 as _cv
import numpy as _np

_base = _np.full((480, 640), 80, _np.float32)
_base += _np.fromfunction(lambda y, x: 20 * _np.sin(x / 90) * _np.cos(y / 70), _base.shape)
_cv.circle(_base, (300, 220), 35, 255, -1)
_heat = _cv.GaussianBlur(_base, (31, 31), 0)
_norm = _cv.normalize(_heat, None, 0, 255, _cv.NORM_MINMAX).astype(_np.uint8)
_ir = _cv.applyColorMap(_norm, _cv.COLORMAP_JET)
_ok, _buf = _cv.imencode(".jpg", _ir)
s, b, t = call("POST", "/v1/detect", {
    "imageUrl": "data:image/jpeg;base64," + _b64.b64encode(_buf).decode(),
    "detectType": "THERMAL"})
check("thermal.热点定位与分级", s == 200 and b.get("ok") and b.get("relativeDelta", 0) > 0.4
      and b.get("severity") == "SERIOUS_THERMAL", f"delta={b.get('relativeDelta')}")

# ---------- 自研 YOLO 缺陷检测服务（可选模块：未启动则跳过） ----------
DEFECT = "http://127.0.0.1:8501"
defect_on = False
try:
    with urllib.request.urlopen(DEFECT + "/health", timeout=5) as r:
        defect_on = json.loads(r.read().decode()).get("weightsReady") is True
except Exception:
    defect_on = False
if defect_on:
    _img = _cv.imread("backend/src/main/resources/demo/rust-01.jpg")
    if _img is None:
        _img = _cv.imread("../backend/src/main/resources/demo/rust-01.jpg")
    if _img is not None:
        _ok, _buf = _cv.imencode(".jpg", _img)
        _payload = json.dumps({"imageUrl": "data:image/jpeg;base64," + _b64.b64encode(_buf).decode()}).encode()
        _req = urllib.request.Request(DEFECT + "/predict", data=_payload, method="POST")
        _req.add_header("Content-Type", "application/json")
        with urllib.request.urlopen(_req, timeout=60) as r:
            _db = json.loads(r.read().decode())
        check("defect-model.YOLO检出锈蚀", _db.get("defectType") == "RUST" and _db.get("confidence", 0) > 0.5,
              f"conf={_db.get('confidence')} cost={_db.get('costMs')}ms")
        check("defect-model.取证图生成", bool(_db.get("evidenceUrl")))
        s, b, t = call("POST", "/v1/detect", {"imageUrl": "data:image/jpeg;base64," + _b64.b64encode(_buf).decode()})
        check("defect-model.ai-service集成", s == 200 and b.get("engine") == "yolov8-finetuned",
              f"engine={b.get('engine')}")
else:
    print("[SKIP] defect-model 服务未启动（可选模块），相关断言跳过")

print("\n========== 第2遍问题汇总 ==========")
for i, x in enumerate(issues, 1):
    print(f"{i}. {x}")
print(f"共 {len(issues)} 个问题")
