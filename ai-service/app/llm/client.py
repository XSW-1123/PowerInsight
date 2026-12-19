"""大模型客户端（OpenAI 兼容协议）。

支持华为云盘古 / DeepSeek / ModelArts 等任何兼容 OpenAI Chat Completions
的服务。未配置密钥时返回 None，由上层降级为规则编排模式。

两个入口：
- `chat`：一次性返回文本（用于摘要/诊断等短回答）；
- `chat_stream`：SSE 流式返回，边到边回调（on_text）实现 token 级上屏，
  同时按 OpenAI 规范拼装 tool_calls，供 ReAct 自主任务循环使用。
"""
import json
import logging
import time
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
from typing import Any, Callable, Dict, List, Optional

import httpx

from app.config import get_settings

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class RuntimeLLMConfig:
    """单请求模型配置，不写日志、不落数据库。"""

    base_url: str
    api_key: str
    model: str
    vision_model: str = ""
    timeout: float = 30.0


_LLM_OVERRIDE: ContextVar[Optional[RuntimeLLMConfig]] = ContextVar("llm_override", default=None)


@contextmanager
def llm_scope(config: Optional[RuntimeLLMConfig]):
    token = _LLM_OVERRIDE.set(config)
    try:
        yield
    finally:
        _LLM_OVERRIDE.reset(token)


def normalize_base_url(value: str) -> str:
    base = (value or "").strip().rstrip("/")
    if base.endswith("/chat/completions"):
        base = base[:-len("/chat/completions")].rstrip("/")
    return base


class LLMClient:
    def __init__(self) -> None:
        self.settings = get_settings()

    def _base_url(self) -> str:
        override = _LLM_OVERRIDE.get()
        return normalize_base_url(override.base_url if override else self.settings.llm_base_url)

    def _api_key(self) -> str:
        override = _LLM_OVERRIDE.get()
        return override.api_key if override else self.settings.llm_api_key

    def _model(self) -> str:
        override = _LLM_OVERRIDE.get()
        return override.model if override else self.settings.llm_model

    def _vision_model(self) -> str:
        override = _LLM_OVERRIDE.get()
        if override:
            return override.vision_model or override.model
        return self.settings.llm_vision_model

    def _timeout(self) -> float:
        override = _LLM_OVERRIDE.get()
        return override.timeout if override else self.settings.llm_timeout

    @property
    def available(self) -> bool:
        override = _LLM_OVERRIDE.get()
        if override:
            return bool(override.base_url and override.model)
        return self.settings.llm_enabled

    def _headers(self) -> Dict[str, str]:
        headers = {"Content-Type": "application/json"}
        key = self._api_key()
        if key:
            headers["Authorization"] = f"Bearer {key}"
        return headers

    def chat(self, messages: List[Dict[str, str]], temperature: float = 0.3) -> Optional[str]:
        """调用大模型，失败或未配置时返回 None（触发降级）。"""
        if not self.available:
            return None
        url = f"{self._base_url()}/chat/completions"
        payload: Dict[str, Any] = {
            "model": self._model(),
            "messages": messages,
            "temperature": temperature,
        }
        try:
            with httpx.Client(timeout=self._timeout()) as client:
                resp = client.post(url, headers=self._headers(), json=payload)
                resp.raise_for_status()
                data = resp.json()
                return data["choices"][0]["message"]["content"]
        except Exception as exc:  # noqa: BLE001 - 降级是预期行为
            logger.warning("LLM 调用失败，降级为规则模式: %s", exc)
            return None

    def chat_stream(self, messages: List[Dict[str, Any]], temperature: float = 0.2,
                    tools: Optional[List[Dict[str, Any]]] = None,
                    on_text: Optional[Callable[[str], None]] = None) -> Optional[Dict[str, Any]]:
        """SSE 流式对话。

        返回 {"content": 累计文本, "tool_calls": [{"id", "name", "arguments": dict}]}；
        未配置密钥、网络失败或服务不支持流式时返回 None（上层回退规则流程）。
        流式不可用时会自动尝试一次非流式调用（同样带 tools），提升兼容性。
        """
        if not self.available:
            return None
        url = f"{self._base_url()}/chat/completions"
        payload: Dict[str, Any] = {
            "model": self._model(),
            "messages": messages,
            "temperature": temperature,
            "stream": True,
        }
        if tools:
            payload["tools"] = tools
            payload["tool_choice"] = "auto"

        content_parts: List[str] = []
        # index -> {"id":..., "name":..., "arguments": 拼接中的 JSON 字符串}
        calls: Dict[int, Dict[str, str]] = {}
        try:
            with httpx.Client(timeout=self._timeout()) as client:
                with client.stream("POST", url, headers=self._headers(), json=payload) as resp:
                    resp.raise_for_status()
                    for line in resp.iter_lines():
                        if not line:
                            continue
                        if not line.startswith("data:"):
                            continue
                        raw = line[5:].strip()
                        if raw == "[DONE]":
                            break
                        try:
                            chunk = json.loads(raw)
                        except json.JSONDecodeError:
                            continue
                        choices = chunk.get("choices") or []
                        if not choices:
                            continue
                        delta = choices[0].get("delta") or {}
                        piece = delta.get("content") or ""
                        if piece:
                            content_parts.append(piece)
                            if on_text is not None:
                                try:
                                    on_text(piece)
                                except Exception:  # noqa: BLE001 - 回调失败不影响流
                                    pass
                        for tc in delta.get("tool_calls") or []:
                            idx = int(tc.get("index", 0))
                            slot = calls.setdefault(idx, {"id": "", "name": "", "arguments": ""})
                            if tc.get("id"):
                                slot["id"] = tc["id"]
                            fn = tc.get("function") or {}
                            if fn.get("name"):
                                slot["name"] = fn["name"]
                            if fn.get("arguments"):
                                slot["arguments"] += fn["arguments"]
        except Exception as exc:  # noqa: BLE001 - 尝试非流式兜底
            logger.warning("流式调用失败，尝试非流式: %s", exc)
            return self._chat_once(messages, temperature, tools)

        parsed_calls = []
        for idx in sorted(calls):
            slot = calls[idx]
            args: Any = {}
            if slot["arguments"]:
                try:
                    args = json.loads(slot["arguments"])
                except json.JSONDecodeError:
                    args = {}
            parsed_calls.append({"id": slot["id"] or f"call_{idx}", "name": slot["name"],
                                 "arguments": args if isinstance(args, dict) else {}})
        return {"content": "".join(content_parts), "tool_calls": parsed_calls}

    def _chat_once(self, messages: List[Dict[str, Any]], temperature: float,
                   tools: Optional[List[Dict[str, Any]]]) -> Optional[Dict[str, Any]]:
        """非流式兜底：一次拿完整回复（含 tool_calls）。"""
        url = f"{self._base_url()}/chat/completions"
        payload: Dict[str, Any] = {
            "model": self._model(),
            "messages": messages,
            "temperature": temperature,
        }
        if tools:
            payload["tools"] = tools
            payload["tool_choice"] = "auto"
        try:
            with httpx.Client(timeout=self._timeout()) as client:
                resp = client.post(url, headers=self._headers(), json=payload)
                resp.raise_for_status()
                msg = (resp.json()["choices"][0].get("message") or {})
                content = msg.get("content") or ""
                calls = []
                for tc in msg.get("tool_calls") or []:
                    fn = tc.get("function") or {}
                    try:
                        args = json.loads(fn.get("arguments") or "{}")
                    except json.JSONDecodeError:
                        args = {}
                    calls.append({"id": tc.get("id") or "", "name": fn.get("name") or "",
                                  "arguments": args if isinstance(args, dict) else {}})
                return {"content": content, "tool_calls": calls}
        except Exception as exc:  # noqa: BLE001
            logger.warning("LLM 调用失败，降级为规则模式: %s", exc)
            return None

    def summarize(self, prompt: str) -> Optional[str]:
        return self.chat([{"role": "user", "content": prompt}])

    def chat_vision(self, prompt: str, image_url: str, temperature: float = 0.2) -> Optional[str]:
        """多模态识图：把图片与提示词一起发给视觉大模型，返回模型原始文本。

        图片地址支持公网 URL 与 data URL（base64）两种形态，均按 OpenAI
        兼容的 image_url 内容块传递。未配置模型或调用失败返回 None（上层走
        YOLO 通道或演示兜底，不影响巡检链路）。
        """
        if not self.available:
            return None
        url = f"{self._base_url()}/chat/completions"
        payload: Dict[str, Any] = {
            "model": self._vision_model(),
            "temperature": temperature,
            "messages": [{
                "role": "user",
                "content": [
                    {"type": "text", "text": prompt},
                    {"type": "image_url", "image_url": {"url": image_url}},
                ],
            }],
        }
        try:
            with httpx.Client(timeout=self._timeout()) as client:
                resp = client.post(url, headers=self._headers(), json=payload)
                resp.raise_for_status()
                return (resp.json()["choices"][0].get("message") or {}).get("content")
        except Exception as exc:  # noqa: BLE001 - 降级是预期行为
            logger.warning("视觉模型调用失败，降级为本地通道: %s", exc)
            return None


def probe_llm_connection(config: RuntimeLLMConfig) -> Dict[str, Any]:
        """用最小真实对话验证地址、密钥与模型名，不持久化也不回显密钥。"""
        from urllib.parse import urlparse

        base = normalize_base_url(config.base_url)
        endpoint = f"{base}/chat/completions"
        started = time.perf_counter()
        headers = {"Content-Type": "application/json"}
        if config.api_key:
            headers["Authorization"] = f"Bearer {config.api_key}"
        payload = {
            "model": config.model,
            "messages": [{"role": "user", "content": "仅回复 OK"}],
            "temperature": 0.2,
        }
        result: Dict[str, Any] = {
            "ok": False,
            "model": config.model,
            "endpointHost": urlparse(base).hostname or "",
        }
        try:
            with httpx.Client(timeout=min(config.timeout, 30.0)) as client:
                resp = client.post(endpoint, headers=headers, json=payload)
            result["latencyMs"] = int((time.perf_counter() - started) * 1000)
            if resp.status_code >= 400:
                detail = ""
                try:
                    body = resp.json()
                    detail = str((body.get("error") or {}).get("message") or body.get("message") or "")
                except Exception:  # noqa: BLE001
                    detail = resp.text[:180]
                if config.api_key:
                    detail = detail.replace(config.api_key, "***")
                result.update({
                    "status": resp.status_code,
                    "message": f"服务返回 HTTP {resp.status_code}" + (f"：{detail[:180]}" if detail else ""),
                })
                return result
            body = resp.json()
            choices = body.get("choices") or []
            if not choices:
                result["message"] = "连接成功，但响应不含 choices，可能不是 OpenAI Chat Completions 兼容接口"
                return result
            text = ((choices[0].get("message") or {}).get("content") or "").strip()
            result.update({"ok": True, "message": "连接成功，模型已真实响应",
                           "sample": text[:80]})
            return result
        except httpx.TimeoutException:
            result["latencyMs"] = int((time.perf_counter() - started) * 1000)
            result["message"] = "连接超时：AI 服务无法在限定时间内到达模型地址，请检查网络、防火墙或模型负载"
            return result
        except httpx.ConnectError:
            result["latencyMs"] = int((time.perf_counter() - started) * 1000)
            result["message"] = ("无法从 AI 服务连接模型地址：请检查服务地址、DNS、端口、"
                                 "HTTPS 证书及服务器出网策略")
            return result
        except httpx.HTTPError as exc:
            result["latencyMs"] = int((time.perf_counter() - started) * 1000)
            result["message"] = f"模型服务通信失败：{type(exc).__name__}"
            return result
        except (ValueError, KeyError, TypeError):
            result["latencyMs"] = int((time.perf_counter() - started) * 1000)
            result["message"] = "服务有响应，但返回内容不是有效的 OpenAI 兼容 JSON"
            return result
        except Exception as exc:  # noqa: BLE001
            result["latencyMs"] = int((time.perf_counter() - started) * 1000)
            result["message"] = f"连接失败：{type(exc).__name__}"
            return result


llm_client = LLMClient()