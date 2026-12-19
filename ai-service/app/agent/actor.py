"""Agent 执行上下文：真实用户委托身份与角色。

浏览器 Bearer 令牌随请求进入 Python，工具调用原样转发给 Java 后端。
Python 不自行信任调用方声明的 role；委托角色通过 /auth/me 从 Java 校验。
"""
from __future__ import annotations

from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
from typing import Optional


@dataclass(frozen=True)
class Actor:
    user_id: Optional[int]
    username: str
    real_name: str
    role: str
    token: str = ""
    delegated: bool = True


SYSTEM_ACTOR = Actor(
    user_id=0,
    username="ai-agent",
    real_name="巡检 Agent",
    role="AGENT",
    delegated=False,
)

_ACTOR: ContextVar[Actor] = ContextVar("agent_actor", default=SYSTEM_ACTOR)


def current_actor() -> Actor:
    return _ACTOR.get()


@contextmanager
def actor_scope(actor: Actor):
    token = _ACTOR.set(actor)
    try:
        yield
    finally:
        _ACTOR.reset(token)
