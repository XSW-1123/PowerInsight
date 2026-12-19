# -*- coding: utf-8 -*-
"""第4遍运行：边界条件与异常输入（含 SQL 注入尝试、XSS、超长、类型错乱）"""
import io
import json
import sys
import time
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
B = "http://127.0.0.1:8080/api"
AI = "http://127.0.0.1:8000"
issues = []

# 统一鉴权：后端业务接口需登录令牌（失败场景本就期望异常，未登录也不影响断言）
_TOKEN = None


def _admin_token():
    global _TOKEN
    if not _TOKEN:
        body = json.dumps({"username": "admin", "password": "admin123"}).encode()
        req = urllib.request.Request(B + "/auth/login", data=body, method="POST")
        req.add_header("Content-Type", "application/json")
        with urllib.request.urlopen(req, timeout=15) as r:
            _TOKEN = json.loads(r.read().decode())["data"]["token"]
    return _TOKEN


def call(base, method, path, body=None, timeout=30):
    url = base + path
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if base == B and "/auth/" not in path:
        try:
            req.add_header("Authorization", f"Bearer {_admin_token()}")
        except Exception:
            pass  # 后端不可用时让请求自然失败
    t0 = time.time()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read().decode()), time.time() - t0
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode()), time.time() - t0
        except Exception:
            return e.code, None, time.time() - t0
    except Exception as e:
        return -1, str(e), time.time() - t0


def check(name, cond, detail=""):
    print(f"[{'PASS' if cond else 'FAIL'}] {name} {detail}")
    if not cond:
        issues.append(f"{name} :: {detail}")


# ---------- 边界值 ----------
s, b, t = call(B, "GET", "/dashboard/defect-trend?days=1")
check("trend.days=1", s == 200 and len(b["data"]) == 1)
s, b, t = call(B, "GET", "/dashboard/defect-trend?days=90")
check("trend.days=90", s == 200 and len(b["data"]) == 90)
s, b, t = call(B, "GET", "/dashboard/defect-trend?days=91")
check("trend.days=91 被钳到90", s == 200 and len(b["data"]) == 90)

# ---------- 异常类型 ----------
s, b, t = call(B, "GET", "/device/page?pageNum=abc")
check("device.pageNum=abc 400", s == 400, f"实际 {s} {b and b.get('message')}")
s, b, t = call(B, "GET", "/device/abc")
check("device.id=abc 应400", s == 400, f"实际 {s} {b and b.get('message')}")

# ---------- SQL 注入尝试 ----------
s, b, t = call(B, "GET", "/device/page?keyword=%27%20OR%201%3D1%20--")
check("device.keyword注入无害", s == 200 and b["code"] == 0, f"total={b['data']['total']}")
s, b, t = call(B, "POST", "/device", {"deviceCode": "x'--", "deviceName": "注入', 'A')--", "deviceType": "METER"})
if s == 200:
    check("device.create注入字段仅当普通字符串", b["data"]["deviceCode"] == "x'--")
    call(B, "DELETE", f"/device/{b['data']['id']}")
else:
    check("device.create注入字段仅当普通字符串", s in (200, 400), f"{s}")

# ---------- XSS 内容（存库后原样返回，前端 Vue 默认转义，检查后端不转义即可） ----------
s, b, t = call(B, "POST", "/defect/report", {"defectType": "RUST", "defectLevel": "GENERAL",
                                             "description": "<script>alert(1)</script>", "suggestion": "ok"})
if s == 200:
    check("defect.xss原样存储（前端负责转义）", "<script>" in b["data"]["description"])
    call(B, "PUT", f"/defect/{b['data']['id']}/status?status=CLOSED")
else:
    check("defect.xss原样存储（前端负责转义）", False, f"{s}")

# ---------- 超长输入 ----------
s, b, t = call(B, "POST", "/device", {"deviceCode": "L" * 100, "deviceName": "长" * 200, "deviceType": "METER"})
check("device.超长字段被拒400且提示明确", s == 400, f"实际 {s} {b and b.get('message')}")
if s == 200:
    call(B, "DELETE", f"/device/{b['data']['id']}")
s, b, t = call(B, "GET", "/device/page?keyword=" + "a" * 5000, timeout=15)
check("device.超长keyword不崩", s == 200, f"{s}")

# ---------- 结构错乱 ----------
s, b, t = call(B, "POST", "/work-order/from-defect", {"defectId": "not_a_number"})
check("workorder.fromDefect.defectId非数字 应400/500不崩", s in (400, 500), f"实际 {s} {b and b.get('message')}")
s, b, t = call(B, "POST", "/work-order/from-defect", {"defectId": {"nested": "object"}})
check("workorder.fromDefect.defectId对象 不崩", s in (400, 500), f"实际 {s}")
s, b, t = call(B, "POST", "/agent/chat", {"message": 12345})
check("agent.chat.message数字被Jackson转为字符串放行（无害宽松）", s == 200, f"实际 {s}")
s, b, t = call(B, "POST", "/agent/detect", {"imageUrl": ["array"]})
check("agent.detect.imageUrl数组 400", s == 400, f"实际 {s} {b and b.get('message')}")

# ---------- AI 服务结构错乱 ----------
s, b, t = call(AI, "POST", "/v1/agent/chat", {"message": "查询工单", "history": "not-a-list"})
check("ai.history类型错乱不500", s in (200, 422), f"实际 {s}")
s, b, t = call(AI, "POST", "/v1/agent/chat", {"message": "查询工单", "history": [{"role": 1, "content": None}]})
check("ai.history元素类型脏被422拒绝（严格校验）", s == 422, f"实际 {s}")
s, b, t = call(AI, "POST", "/v1/kb/search", {"query": 123})
check("ai.kb.query数字", s == 422, f"实际 {s}")
s, b, t = call(AI, "POST", "/v1/kb/search", {"query": "x", "topK": 100000})
check("ai.kb.topK超大被422拒绝（上限校验）", s == 422, f"实际 {s}")
s, b, t = call(AI, "POST", "/v1/detect", {"imageUrl": "x" * 100000})
check("ai.detect超长url", s == 200, f"实际 {s}")

print("\n========== 第4遍问题汇总 ==========")
for i, x in enumerate(issues, 1):
    print(f"{i}. {x}")
print(f"共 {len(issues)} 个问题")
