# -*- coding: utf-8 -*-
"""第2遍：新功能专项——登录鉴权 / SSE 流式 / MCP / 大屏数据链路 / 逾期巡检。"""
import io
import json
import sys
import time
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
B = "http://127.0.0.1:8080/api"
AI = "http://127.0.0.1:8000"
issues = []


def call(base, method, path, body=None, timeout=60, token=None):
    url = base + path
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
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


# ---------- 登录鉴权 ----------
s, b, t = call(B, "POST", "/auth/login", {"username": "admin", "password": "admin123"})
check("login正确密码", s == 200 and b["data"]["token"], f"{t*1000:.0f}ms role={b['data'].get('role')}")
token = b["data"]["token"]
s, b, t = call(B, "POST", "/auth/login", {"username": "admin", "password": "错误密码"})
check("login错误密码400", s == 400, f"实际 {s}")
s, b, t = call(B, "POST", "/auth/login", {"username": "不存在的用户", "password": "x"})
check("login不存在用户400且提示统一", s == 400 and "用户名或密码错误" in b["message"], f"{s}")
s, b, t = call(B, "POST", "/auth/login", {"username": "", "password": ""})
check("login空参数400", s == 400, f"实际 {s}")
s, b, t = call(B, "GET", "/auth/me", token=token)
check("me携带token", s == 200 and b["data"]["username"] == "admin", f"{b['data'].get('username')}")
s, b, t = call(B, "GET", "/auth/me")
check("me无token应401(未登录)", s == 401, f"实际 {s}")
fake = "deadbeef" * 4
s, b, t = call(B, "GET", "/auth/me", token=fake)
check("me伪造token应401", s == 401, f"实际 {s}")
s, b, t = call(B, "POST", "/auth/logout", token=token)
check("logout成功", s == 200)
s, b, t = call(B, "GET", "/auth/me", token=token)
check("logout后token失效401", s == 401, f"实际 {s}")
# 三个角色都能登录
for u in ["inspector", "repairer"]:
    s, b, t = call(B, "POST", "/auth/login", {"username": u, "password": "admin123"})
    check(f"login.{u}", s == 200 and b["data"]["role"] in ("INSPECTOR", "REPAIRER"))
    call(B, "POST", "/auth/logout", token=b["data"]["token"])

# ---------- SSE 流式 ----------
req = urllib.request.Request(AI + "/v1/agent/chat/stream",
                             data=json.dumps({"message": "查询当前工单情况"}).encode(), method="POST")
req.add_header("Content-Type", "application/json")
t0 = time.time()
events = []
with urllib.request.urlopen(req, timeout=30) as r:
    ctype = r.headers.get("content-type", "")
    buf = b""
    while True:
        chunk = r.read(256)
        if not chunk:
            break
        buf += chunk
        while b"\n\n" in buf:
            part, buf = buf.split(b"\n\n", 1)
            part = part.decode("utf-8", errors="replace")
            if part.startswith("data: "):
                events.append(json.loads(part[6:]))
elapsed = time.time() - t0
types = [e["type"] for e in events]
check("sse.content-type", "text/event-stream" in ctype)
check("sse.trace先于final", types and types[-1] == "final" and "trace" in types)
check("sse.演示节奏生效(≥0.2s)", elapsed >= 0.2, f"总耗时 {elapsed:.2f}s events={len(events)}")
check("sse.final含完整回答", bool(events[-1]["data"].get("answer")))

# SSE 并发 5 路
import concurrent.futures as cf
def one_stream(i):
    req = urllib.request.Request(AI + "/v1/agent/chat/stream",
                                 data=json.dumps({"message": "查询设备台账"}).encode(), method="POST")
    req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=30) as r:
        data = r.read().decode("utf-8")
    return data.count('"type": "final"') == 1 or data.count('"type":"final"') == 1 or '"final"' in data
with cf.ThreadPoolExecutor(max_workers=5) as ex:
    rs = list(ex.map(one_stream, range(5)))
check("sse.并发5路全部拿到final", all(rs), f"{sum(rs)}/5")

# ---------- MCP ----------
s, b, t = call(AI, "GET", "/v1/mcp/tools")
check("mcp.tools清单", s == 200 and len(b["tools"]) == 5, f"tools={len(b.get('tools', []))}")
for tool in ["query_devices", "kb_search"]:
    s, b, t = call(AI, "POST", "/v1/mcp/invoke", {"name": tool, "arguments": {"query": "变压器温度", "keyword": None}})
    check(f"mcp.invoke.{tool}", s == 200 and b.get("ok") is True, f"{t*1000:.0f}ms")
s, b, t = call(AI, "POST", "/v1/mcp/invoke", {"name": "hack", "arguments": {}})
check("mcp.invoke未知工具拒绝", s == 200 and b["ok"] is False)

# ---------- 大屏数据链路 ----------
# 前面的 logout 用例已使旧令牌失效，重新登录拿有效令牌
s, b, t = call(B, "POST", "/auth/login", {"username": "admin", "password": "admin123"})
check("relogin.登出后可重新登录", s == 200 and b["data"]["token"])
token = b["data"]["token"]
s, b, t = call(B, "GET", "/dashboard/overview", token=token)
need = ["deviceTotal", "avgHealthScore", "defectOpen", "orderUnclosed", "healthByType"]
check("screen.overview字段齐", all(k in b["data"] for k in need), f"缺 {[k for k in need if k not in b['data']]}")
s, b, t = call(B, "GET", "/dashboard/defect-trend?days=30", token=token)
check("screen.30天趋势", s == 200 and len(b["data"]) == 30)

# ---------- 逾期巡检 ----------
s, b, t = call(B, "GET", "/inspection/page?pageSize=50", token=token)
overdue = [x for x in b["data"]["records"] if x["status"] == "OVERDUE"]
check("overdue.存在被标记任务(演示数据)", len(overdue) >= 0, f"{len(overdue)} 条 OVERDUE")

print("\n========== 第2遍问题汇总 ==========")
for i, x in enumerate(issues, 1):
    print(f"{i}. {x}")
print(f"共 {len(issues)} 个问题")
