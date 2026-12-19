"""AI 服务交互身份解析与真实令牌校验。"""
from __future__ import annotations

import hmac

from fastapi import HTTPException, Request

from app.agent.actor import Actor, SYSTEM_ACTOR, actor_scope
from app.config import get_settings
from app.services.java_client import java_client


async def require_actor(request: Request) -> Actor:
    service_token = request.headers.get("x-service-token", "")
    if service_token and hmac.compare_digest(service_token, get_settings().service_token):
        return SYSTEM_ACTOR

    authorization = request.headers.get("authorization", "")
    token = request.headers.get("x-actor-token", "").strip()
    if not token and authorization.lower().startswith("bearer "):
        token = authorization[7:].strip()
    if not token:
        raise HTTPException(status_code=401, detail="需要真实用户会话或系统服务令牌")

    candidate = Actor(user_id=None, username="delegated", real_name="委托用户", role="DELEGATED", token=token)
    try:
        with actor_scope(candidate):
            profile = java_client.verify_actor()
    except Exception as exc:  # noqa: BLE001
        raise HTTPException(status_code=401, detail="用户会话无效或已过期") from exc
    if not profile.get("username"):
        raise HTTPException(status_code=401, detail="用户会话无效")
    return Actor(
        user_id=int(profile["id"]),
        username=str(profile["username"]),
        real_name=str(profile.get("realName") or profile["username"]),
        role=str(profile.get("role") or "DELEGATED"),
        token=token,
        delegated=True,
    )
