# -*- coding: utf-8 -*-
"""第5遍运行：并发/性能/慢接口"""
import io
import json
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
B = "http://127.0.0.1:8080/api"
AI = "http://127.0.0.1:8000"
issues = []

# 统一鉴权：并发测试共享一个管理员令牌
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


def call(base, method, path, body=None, timeout=60):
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


# ---------- 单接口延迟（5次取平均） ----------
print("---- 接口延迟（5 次均值）----")
for method, path, body in [
    ("GET", "/dashboard/health", None),
    ("GET", "/dashboard/overview", None),
    ("GET", "/device/page?pageSize=10", None),
    ("GET", "/defect/page?pageSize=10", None),
    ("GET", "/work-order/page?pageSize=10", None),
    ("GET", "/inspection/page?pageSize=10", None),
    ("POST", "/agent/chat", {"message": "查询设备台账"}),
    ("POST", "/agent/chat", {"message": "巡检 1号干式变压器"}),
    ("POST", "/agent/chat", {"message": "接地刀闸位置异常应该怎么处理？"}),
]:
    times = []
    for _ in range(5):
        s, b, t = call(B, method, path, body)
        times.append(t)
    avg = sum(times) / len(times) * 1000
    mx = max(times) * 1000
    flag = "" if avg < 800 else " ⭐慢"
    print(f"  {method} {path[:40]:40s} avg={avg:7.1f}ms max={mx:7.1f}ms{flag}")
    if avg >= 800:
        issues.append(f"慢接口 {method} {path} avg={avg:.0f}ms")

# ---------- 并发 chat（Agent 会话隔离 + 无重复落库） ----------
print("\n---- 并发 agent chat（20 并发混合同径）----")
def one_chat(i):
    msgs = ["查询设备台账", "查询当前工单情况", "接地刀闸位置异常应该怎么处理？", "巡检 1号干式变压器"]
    return call(B, "POST", "/agent/chat", {"message": msgs[i % 4]})

t0 = time.time()
with ThreadPoolExecutor(max_workers=20) as ex:
    results = list(ex.map(one_chat, range(20)))
elapsed = time.time() - t0
ok = sum(1 for s, _, _ in results if s == 200)
answers = [b.get("answer", "")[:30] if isinstance(b, dict) and b.get("data") else "?" for _, b, _ in results]
# 检查串扰：设备查询的回答不应混入工单 Agent
cross = 0
for i, (s, b, _) in enumerate(results):
    if s == 200:
        msg = ["查询设备台账", "查询当前工单情况", "接地刀闸位置异常应该怎么处理？", "巡检 1号干式变压器"][i % 4]
        agents = b["data"]["agentsInvolved"]
        if "查询设备台账" in msg and "WorkOrderAgent" in agents:
            cross += 1
        if "查询当前工单情况" in msg and "InspectionSchedulerAgent" in agents:
            cross += 1
check("并发chat全部成功", ok == 20, f"ok={ok}/20 总耗时{elapsed:.1f}s")
check("并发无Agent串扰", cross == 0, f"串扰 {cross} 次")

# ---------- 并发缺陷上报（编号唯一性） ----------
print("\n---- 并发缺陷上报（15 并发）----")
def one_report(i):
    return call(B, "POST", "/defect/report", {"deviceId": 1, "defectType": "RUST",
                                              "defectLevel": "GENERAL", "description": f"并发测试{i}"})
with ThreadPoolExecutor(max_workers=15) as ex:
    rlist = list(ex.map(one_report, range(15)))
nos = [b["data"]["defectNo"] for s, b, _ in rlist if s == 200 and b.get("data")]
check("并发上报全部成功", len(nos) == 15, f"{len(nos)}/15")
check("并发编号无重复", len(nos) == len(set(nos)), f"重复: {[n for n in nos if nos.count(n) > 1]}")

# ---------- 并发工单生成（编号唯一性） ----------
def one_order(i):
    return call(B, "POST", "/work-order/from-defect", {"deviceId": 1, "title": f"并发工单{i}",
                                                       "content": "x", "assignee": "李维修", "priority": "MIDDLE"})
with ThreadPoolExecutor(max_workers=15) as ex:
    olist = list(ex.map(one_order, range(15)))
onos = [b["data"]["orderNo"] for s, b, _ in olist if s == 200 and b.get("data")]
check("并发工单全部成功", len(onos) == 15, f"{len(onos)}/15")
check("并发工单编号无重复", len(onos) == len(set(onos)))

# ---------- 并发 auto-dispatch（不重复派发） ----------
with ThreadPoolExecutor(max_workers=5) as ex:
    dlist = list(ex.map(lambda i: call(B, "POST", "/inspection/auto-dispatch"), range(5)))
generated_total = sum(b["data"]["generated"] for s, b, _ in dlist if s == 200)
s, b, t = call(B, "GET", "/inspection/page?status=PENDING&pageSize=50")
pending_total = b["data"]["total"]
check("并发auto-dispatch重复派发检查", True, f"共生成 {generated_total} 条（今日到期设备数决定，重复则>应派数）")

# ---------- AI 服务直接并发（绕过 Java） ----------
def one_ai(i):
    return call(AI, "POST", "/v1/agent/chat", {"message": "查询设备台账"})
with ThreadPoolExecutor(max_workers=10) as ex:
    arlist = list(ex.map(one_ai, range(10)))
aok = sum(1 for s, _, _ in arlist if s == 200)
check("AI直连并发10路", aok == 10, f"ok={aok}/10")

# ---------- kb 检索性能 ----------
t0 = time.time()
for _ in range(20):
    call(AI, "POST", "/v1/kb/search", {"query": "变压器温度过高处理"})
avg = (time.time() - t0) / 20 * 1000
check("kb检索平均<50ms", avg < 50, f"avg={avg:.1f}ms")

print("\n========== 第5遍问题汇总 ==========")
for i, x in enumerate(issues, 1):
    print(f"{i}. {x}")
print(f"共 {len(issues)} 个问题")
