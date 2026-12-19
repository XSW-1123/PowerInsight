# -*- coding: utf-8 -*-
"""第1遍运行：全部 REST API 逐个测试（本轮只读+完整业务流，输出问题清单）"""
import io
import json
import sys
import time
import urllib.request
import urllib.parse

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
BASE = "http://127.0.0.1:8080/api"
issues = []

# 统一鉴权：后端全部业务接口需登录令牌（演示账号见 sql/schema.sql）
_TOKENS = {}


def login_as(username, password="admin123"):
    """登录并缓存令牌；登录接口在白名单内，无需令牌。"""
    if username in _TOKENS:
        return _TOKENS[username]
    body = json.dumps({"username": username, "password": password}).encode()
    req = urllib.request.Request(BASE + "/auth/login", data=body, method="POST")
    req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=15) as r:
        data = json.loads(r.read().decode())
    assert data["code"] == 0, f"登录失败: {data}"
    _TOKENS[username] = data["data"]["token"]
    return _TOKENS[username]


def call(method, path, body=None, timeout=30, token=None):
    url = BASE + path
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token is None:
        try:
            token = login_as("admin")
        except Exception:
            token = None  # 后端未启动等场景：让请求自然失败并报告
    if token:
        req.add_header("Authorization", f"Bearer {token}")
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
    mark = "PASS" if cond else "FAIL"
    print(f"[{mark}] {name} {detail}")
    if not cond:
        issues.append(f"{name} :: {detail}")


# ---------- 看板 ----------
s, b, t = call("GET", "/dashboard/health")
check("health", s == 200 and b["code"] == 0)
s, b, t = call("GET", "/dashboard/overview")
check("overview", s == 200 and b["code"] == 0 and "defectTotal" in b["data"], f"{t*1000:.0f}ms")
s, b, t = call("GET", "/dashboard/defect-trend?days=7")
check("trend7", s == 200 and len(b["data"]) == 7)

# ---------- 设备 ----------
s, b, t = call("GET", "/device/page?pageSize=100")
devices = b["data"]["records"]
check("device.page", s == 200 and len(devices) > 0, f"{len(devices)} 台")
kw = urllib.parse.quote("变压器")
s, b, t = call("GET", f"/device/page?keyword={kw}")
check("device.keyword中文", all("变压器" in r["deviceName"] for r in b["data"]["records"]), f"total={b['data']['total']}")
s, b, t = call("GET", "/device/99999")
check("device.404", s == 404 and b["code"] == 404)
s, b, t = call("POST", "/device", {"deviceCode": "", "deviceName": "", "deviceType": ""})
check("device.create校验失败返回400", s == 400, f"实际 {s} {b and b.get('message')}")
# 重复编号
dup_code = devices[0]["deviceCode"]
s, b, t = call("POST", "/device", {"deviceCode": dup_code, "deviceName": "dup", "deviceType": "METER"})
check("device.create重复编号拒绝", s == 500 and "已存在" in (b or {}).get("message", ""), f"实际 {s}")

# 完整设备 CRUD 生命周期
s, b, t = call("POST", "/device", {"deviceCode": "TEST-R1", "deviceName": "测试设备R1", "deviceType": "METER",
                                   "location": "测试", "roomCode": "TS", "status": "RUNNING",
                                   "healthScore": 90, "inspectCycleDays": 7})
check("device.create", s == 200 and b["data"]["id"], f"{t*1000:.0f}ms")
tid = b["data"]["id"]
check("device.create自动算下次巡检", b["data"]["nextInspectDate"] is not None)
s, b, t = call("PUT", "/device", {"id": tid, "deviceCode": "TEST-R1", "deviceName": "测试设备R1改", "deviceType": "METER"})
check("device.update", s == 200)
s, b, t = call("GET", f"/device/{tid}")
check("device.update生效", b["data"]["deviceName"] == "测试设备R1改")
s, b, t = call("DELETE", f"/device/{tid}")
check("device.delete", s == 200)
s, b, t = call("GET", f"/device/{tid}")
check("device.delete后404", s == 404)

# ---------- 巡检 ----------
s, b, t = call("GET", "/inspection/page?pageSize=5")
check("inspection.page", s == 200, f"total={b['data']['total']}")
s, b, t = call("POST", "/inspection/auto-dispatch")
check("inspection.autoDispatch幂等", s == 200, f"{b['data']}")
s2, b2, t2 = call("POST", "/inspection/auto-dispatch")
check("inspection.autoDispatch重复调用不重复生成", b2["data"]["generated"] == 0, f"第二次 generated={b2['data']['generated']}")
s, b, t = call("POST", "/inspection/99999/start?assignee=x")
check("inspection.start不存在404", s == 404, f"实际 {s}")
s, b, t = call("GET", "/inspection/page?status=PENDING&pageSize=1")
check("inspection.pending查询", s == 200)
s, b, t = call("POST", "/inspection/99999/finish", {"photos": [], "remark": "x"})
check("inspection.finish不存在404", s == 404, f"实际 {s}")

# ---------- 缺陷 ----------
s, b, t = call("POST", "/defect/report", {"deviceId": 1, "defectType": "RUST", "defectLevel": "GENERAL",
                                          "description": "自检", "suggestion": "打磨除锈"})
check("defect.report", s == 200 and b["data"]["defectNo"].startswith("DF-"), f"no={b['data']['defectNo']}")
check("defect.report返回createTime", b["data"].get("createTime") is not None, f"createTime={b['data'].get('createTime')}")
did = b["data"]["id"]
s, b, t = call("PUT", f"/defect/{did}/status?status=HANDLING")
check("defect.status", s == 200)
from urllib.parse import quote
s, b, t = call("PUT", f"/defect/{did}/status?status={quote('非法值')}")
check("defect.status非法值被拒409", s in (400, 409), f"实际 {s} {b if isinstance(b, str) else (b or {}).get('message')}")
s, b, t = call("PUT", "/defect/99999/status?status=CLOSED")
check("defect.status不存在404", s == 404)
s, b, t = call("GET", "/defect/page?defectLevel=GENERAL&deviceId=1")
check("defect.page组合过滤", s == 200)

# ---------- 工单 ----------
s, b, t = call("POST", "/work-order/from-defect", {"defectId": did, "deviceId": 1, "title": "自检工单",
                                                   "content": "test", "assignee": "张三", "priority": "HIGH"})
check("workorder.fromDefect", s == 200 and b["data"]["orderNo"].startswith("WO-"))
check("workorder.指定人则ASSIGNED", b["data"]["status"] == "ASSIGNED", f"status={b['data']['status']}")
wid = b["data"]["id"]
s, b, t = call("GET", f"/work-order/{wid}")
check("workorder.detail", s == 200 and b["data"]["id"] == wid)
s, b, t = call("GET", "/work-order/99999")
check("workorder.detail不存在返回404", s == 404, f"实际 {s}")
for step, expect in [("handle", "HANDLING"), ("finish", "ACCEPTING"), ("accept", "CLOSED")]:
    s, b, t = call("POST", f"/work-order/{step}/{wid}" + (f"?remark={quote('修好了')}" if step == "finish" else ""))
    check(f"workorder.{step}", s == 200)
s, b, t = call("GET", f"/work-order/{wid}")
check("workorder.闭环后CLOSED", b["data"]["status"] == "CLOSED")
# 已关闭的工单不能再流转（状态机拦截）
s, b, t = call("POST", f"/work-order/handle/{wid}")
check("workorder.已关闭handle被拒409", s == 409, f"实际 {s}")
s, b, t = call("POST", f"/work-order/accept/{wid}")
s, b, t = call("POST", "/work-order/assign/99999?assignee=x")
check("workorder.assign不存在404", s == 404, f"实际 {s}")

# ---------- Agent（经 Java 代理） ----------
s, b, t = call("POST", "/agent/chat", {"message": "查询设备台账"})
check("agent.chat经Java", s == 200 and b["code"] == 0 and "台账" in b["data"]["answer"], f"{t*1000:.0f}ms")
s, b, t = call("POST", "/agent/chat", {"message": ""})
check("agent.chat空消息400", s == 400, f"实际 {s}")
s, b, t = call("POST", "/agent/detect", {"imageUrl": "demo://defect/rust-test.jpg"})
check("agent.detect", s == 200 and "defectType" in b["data"], f"{b['data'].get('defectType')}")
s, b, t = call("POST", "/agent/detect", {"imageUrl": ""})
check("agent.detect空imageUrl", s == 400, f"实际 {s}")
s, b, t = call("POST", "/agent/detect", {})
check("agent.detect缺imageUrl", s == 400, f"实际 {s} {b and b.get('message')}")
s, b, t = call("POST", "/agent/kb/search", {"query": "变压器漏油怎么处理"})
check("agent.kb", s == 200 and len(b["data"]["results"]) > 0, f"hits={len(b['data']['results'])}")

# ---------- 鉴权与新接口（本轮新增） ----------
s, b, t = call("GET", "/device/page", token="")
check("auth.未登录访问业务接口401", s == 401 and b and b.get("code") == 401, f"实际 {s}")
itoken = login_as("inspector")
s, b, t = call("DELETE", "/device/99999", token=itoken)
check("auth.非管理员删除设备403", s == 403, f"实际 {s}")
s, b, t = call("POST", "/work-order/accept/99999", token=itoken)
check("auth.非管理员验收工单403", s == 403, f"实际 {s}")
s, b, t = call("GET", "/user/list?role=REPAIRER")
check("user.list维修人", s == 200 and len(b["data"]) > 0 and "password" not in b["data"][0],
      f"{len(b['data'])} 人")
s, b, t = call("GET", f"/device/{devices[0]['id']}/profile")
check("device.profile履历聚合", s == 200 and b["code"] == 0
      and all(k in b["data"] for k in ("device", "defects", "workOrders", "inspections")))

print("\n========== 第1遍问题汇总 ==========")
for i, x in enumerate(issues, 1):
    print(f"{i}. {x}")
print(f"共 {len(issues)} 个问题")
