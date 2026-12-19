"""MCP 最小权限鉴权。

MCP 规范要求受保护资源区分 401（未认证/令牌无效）与 403（scope 不足），
并在 403 中通过 ``WWW-Authenticate`` 给出 ``insufficient_scope``。本模块把
工具分为只读与可写两类：只读令牌不能上报缺陷或创建工单，减少提示注入、
误调用和令牌泄露造成的业务破坏。
"""
from __future__ import annotations

import hmac
import json
from typing import Any, Dict, Optional, Tuple

READ_SCOPE = "mcp:read"
WRITE_SCOPE = "mcp:write"

# 只有真正改变业务数据的工具才要求写权限；查询、知识检索、草拟/校验不写库。
WRITE_TOOLS = frozenset({"report_defect", "create_work_order"})


def _tool_name(payload: Optional[Dict[str, Any]]) -> str:
    if not isinstance(payload, dict):
        return ""
    if payload.get("name"):
        return str(payload.get("name"))
    params = payload.get("params")
    if isinstance(params, dict) and params.get("name"):
        return str(params.get("name"))
    return ""


def required_scope(path: str, method: str, payload: Optional[Dict[str, Any]]) -> str:
    p = path.rstrip("/") or "/"
    if p == "/v1/mcp/tools":
        return READ_SCOPE
    if p == "/v1/mcp/invoke":
        return WRITE_SCOPE if _tool_name(payload) in WRITE_TOOLS else READ_SCOPE
    if p.startswith("/v1/mcp"):
        if method.upper() in ("GET", "HEAD", "DELETE", "OPTIONS"):
            return READ_SCOPE
        if method.upper() == "POST":
            if isinstance(payload, dict) and payload.get("method") == "tools/call":
                return WRITE_SCOPE if _tool_name(payload) in WRITE_TOOLS else READ_SCOPE
            return READ_SCOPE
    return READ_SCOPE


def _matches(expected: str, supplied: str) -> bool:
    if not expected or not supplied:
        return False
    return hmac.compare_digest(expected, supplied)


def authorize(settings, path: str, method: str, payload: Optional[Dict[str, Any]],
              authorization: str, service_token: str) -> Tuple[bool, str, str]:
    """返回 (是否允许, 必需 scope, 失败类型)。

    失败类型：unauthorized / insufficient_scope / allowed。
    """
    required = required_scope(path, method, payload)
    bearer = authorization[7:].strip() if authorization.lower().startswith("bearer ") else ""
    supplied = bearer or service_token
    read_token = getattr(settings, "mcp_read_token", "")
    write_token = getattr(settings, "mcp_write_token", "")
    if _matches(write_token, supplied):
        return True, required, "allowed"
    if _matches(read_token, supplied):
        if required == WRITE_SCOPE:
            return False, required, "insufficient_scope"
        return True, required, "allowed"
    return False, required, "unauthorized"


class McpScopeMiddleware:
    """纯 ASGI 中间件：先缓存并回放 MCP POST 正文，再交给官方 SDK。

    BaseHTTPMiddleware 会重新包装 receive，直接 ``request.body()`` 可能使下游
    读取不到正文；这里显式回放，避免 tools/call 因空正文失败。
    """

    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope.get("type") != "http" or not scope.get("path", "").startswith("/v1/mcp"):
            await self.app(scope, receive, send)
            return

        method = scope.get("method", "GET")
        body = b""
        if method == "POST":
            chunks = []
            size = 0
            while True:
                message = await receive()
                if message.get("type") != "http.request":
                    break
                chunk = message.get("body", b"")
                size += len(chunk)
                if size > 1024 * 1024:
                    await self._deny(send, 413, "MCP 请求体过大", required_scope(scope["path"], method, None), "invalid_request")
                    return
                chunks.append(chunk)
                if not message.get("more_body", False):
                    break
            body = b"".join(chunks)
            sent = False

            async def replay():
                nonlocal sent
                if not sent:
                    sent = True
                    return {"type": "http.request", "body": body, "more_body": False}
                return {"type": "http.disconnect"}

            receive = replay

        payload = None
        if body:
            try:
                payload = json.loads(body.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                payload = None

        from app.config import get_settings
        headers = {k.decode("latin-1").lower(): v.decode("latin-1") for k, v in scope.get("headers", [])}
        allowed, required, failure = authorize(
            get_settings(), scope["path"], method, payload,
            headers.get("authorization", ""), headers.get("x-service-token", ""))
        if not allowed:
            status = 401 if failure == "unauthorized" else 403
            await self._deny(send, status, "MCP 未认证或令牌无效" if status == 401 else "MCP 令牌权限不足",
                             required, failure)
            return
        await self.app(scope, receive, send)

    @staticmethod
    async def _deny(send, status: int, message: str, scope: str, error: str):
        if status == 401:
            challenge = f'Bearer error="invalid_token", scope="{scope}"'
        elif status == 403:
            challenge = f'Bearer error="insufficient_scope", scope="{scope}"'
        else:
            challenge = ""
        payload = json.dumps({"code": status, "message": message, "requiredScope": scope}, ensure_ascii=False).encode()
        headers = [(b"content-type", b"application/json; charset=utf-8"),
                   (b"content-length", str(len(payload)).encode())]
        if challenge:
            headers.append((b"www-authenticate", challenge.encode()))
        await send({"type": "http.response.start", "status": status, "headers": headers})
        await send({"type": "http.response.body", "body": payload})