"""LLM 客户端单测：请求构造、响应解析、异常降级。

目的：保证评委配置 LLM_BASE_URL/LLM_API_KEY 后 llm 模式开箱即用
（请求头/请求体/解析路径有回归保护），未配置时正确降级。
"""
import json
from unittest import mock

import pytest

from app.config import Settings, get_settings
from app.llm.client import LLMClient, RuntimeLLMConfig, llm_scope, probe_llm_connection
from app.schemas import LLMConfig


def _client(enabled: bool) -> LLMClient:
    c = LLMClient()
    c.settings = mock.Mock(spec=Settings)
    c.settings.llm_enabled = enabled
    c.settings.llm_base_url = "https://llm.example.com/v1"
    c.settings.llm_api_key = "sk-test"
    c.settings.llm_model = "deepseek-test"
    c.settings.llm_timeout = 30.0
    return c


def test_chat_returns_none_when_disabled():
    assert _client(False).chat([{"role": "user", "content": "hi"}]) is None


def test_chat_builds_openai_compatible_request():
    c = _client(True)
    fake_resp = mock.Mock()
    fake_resp.json.return_value = {"choices": [{"message": {"content": "答案"}}]}
    with mock.patch("app.llm.client.httpx.Client") as client_cls:
        http = client_cls.return_value.__enter__.return_value
        http.post.return_value = fake_resp
        out = c.chat([{"role": "user", "content": "问题"}], temperature=0.1)
    assert out == "答案"
    http.post.assert_called_once()
    url, = http.post.call_args.args
    payload = http.post.call_args.kwargs["json"]
    headers = http.post.call_args.kwargs["headers"]
    assert url == "https://llm.example.com/v1/chat/completions"
    assert payload["model"] == "deepseek-test"
    assert payload["temperature"] == 0.1
    assert payload["messages"] == [{"role": "user", "content": "问题"}]
    assert headers["Authorization"] == "Bearer sk-test"


def test_chat_degrades_to_none_on_http_error():
    c = _client(True)
    with mock.patch("app.llm.client.httpx.Client") as client_cls:
        http = client_cls.return_value.__enter__.return_value
        http.post.side_effect = RuntimeError("connect timeout")
        assert c.chat([{"role": "user", "content": "hi"}]) is None


def test_settings_enabled_requires_both_fields(monkeypatch):
    monkeypatch.setenv("LLM_BASE_URL", "https://x/v1")
    monkeypatch.setenv("LLM_API_KEY", "")
    s = Settings()
    assert s.llm_enabled is False


def test_runtime_override_uses_browser_config_without_global_key():
    c = _client(False)
    fake_resp = mock.Mock()
    fake_resp.json.return_value = {"choices": [{"message": {"content": "已连接"}}]}
    with mock.patch("app.llm.client.httpx.Client") as client_cls:
        http = client_cls.return_value.__enter__.return_value
        http.post.return_value = fake_resp
        with llm_scope(RuntimeLLMConfig("https://api.example.com/v1/", "browser-key", "model-x")):
            assert c.available is True
            out = c.chat([{"role": "user", "content": "hi"}])
    assert out == "已连接"
    assert http.post.call_args.args[0] == "https://api.example.com/v1/chat/completions"
    payload = http.post.call_args.kwargs["json"]
    assert payload["model"] == "model-x"
    assert http.post.call_args.kwargs["headers"]["Authorization"] == "Bearer browser-key"


def test_runtime_override_without_key_for_local_model():
    c = _client(False)
    fake_resp = mock.Mock()
    fake_resp.json.return_value = {"choices": [{"message": {"content": "OK"}}]}
    with mock.patch("app.llm.client.httpx.Client") as client_cls:
        http = client_cls.return_value.__enter__.return_value
        http.post.return_value = fake_resp
        with llm_scope(RuntimeLLMConfig("http://127.0.0.1:11434/v1", "", "qwen2.5")):
            assert c.chat([{"role": "user", "content": "hi"}]) == "OK"
    assert "Authorization" not in http.post.call_args.kwargs["headers"]


def test_connection_probe_reports_success_and_never_echoes_key():
    response = mock.Mock(status_code=200)
    response.json.return_value = {"choices": [{"message": {"content": "OK"}}]}
    with mock.patch("app.llm.client.httpx.Client") as client_cls:
        http = client_cls.return_value.__enter__.return_value
        http.post.return_value = response
        result = probe_llm_connection(RuntimeLLMConfig(
            "https://api.example.com/v1", "sk-super-secret", "model-y"))
    assert result["ok"] is True
    assert result["model"] == "model-y"
    assert result["endpointHost"] == "api.example.com"
    assert result["latencyMs"] >= 0
    assert "secret" not in json.dumps(result, ensure_ascii=False)
    assert http.post.call_args.kwargs["json"]["temperature"] == 0.2


def test_connection_probe_reports_bad_key_without_leaking_it():
    response = mock.Mock(status_code=401)
    response.json.return_value = {"error": {"message": "invalid api key sk-super-secret"}}
    with mock.patch("app.llm.client.httpx.Client") as client_cls:
        http = client_cls.return_value.__enter__.return_value
        http.post.return_value = response
        result = probe_llm_connection(RuntimeLLMConfig(
            "https://api.example.com/v1", "sk-super-secret", "model-y"))
    assert result["ok"] is False
    assert result["status"] == 401
    assert "HTTP 401" in result["message"]
    assert "secret" not in json.dumps(result, ensure_ascii=False)


def test_browser_llm_config_rejects_metadata_address():
    with pytest.raises(ValueError, match="云元数据"):
        LLMConfig(baseUrl="http://169.254.169.254/v1", model="x")
    with pytest.raises(ValueError):
        LLMConfig(baseUrl="file:///etc/passwd", model="x")


def test_pangu_maas_openai_base_and_full_endpoint_are_normalized():
    from app.llm.client import normalize_base_url

    base = "https://api.modelarts-maas.com/openai/v1"
    assert normalize_base_url(base) == base
    assert normalize_base_url(base + "/chat/completions") == base
    c = _client(False)
    response = mock.Mock()
    response.json.return_value = {"choices": [{"message": {"content": "OK"}}]}
    with mock.patch("app.llm.client.httpx.Client") as client_cls:
        http = client_cls.return_value.__enter__.return_value
        http.post.return_value = response
        with llm_scope(RuntimeLLMConfig(base, "maas-key", "openpangu-2.0-pro")):
            assert c.chat([{"role": "user", "content": "hi"}]) == "OK"
    assert http.post.call_args.args[0] == base + "/chat/completions"
    assert http.post.call_args.kwargs["json"]["model"] == "openpangu-2.0-pro"
    assert http.post.call_args.kwargs["headers"]["Authorization"] == "Bearer maas-key"


def test_stream_chat_emits_trace_then_final():
    """SSE 流式端点：轨迹事件先于 final，事件为合法 JSON。"""
    from fastapi.testclient import TestClient
    from main import app

    client = TestClient(app)
    with client.stream("POST", "/v1/agent/chat/stream",
                       headers={"X-Service-Token": get_settings().service_token},
                       json={"message": "查询当前工单情况"}) as resp:
        assert resp.status_code == 200
        assert resp.headers["content-type"].startswith("text/event-stream")
        events = []
        for line in resp.iter_lines():
            if line.startswith("data: "):
                events.append(json.loads(line[6:]))
    types = [e["type"] for e in events]
    assert types[-1] == "final"
    assert "trace" in types
    assert types.index("trace") < types.index("final")


def test_mcp_tools_and_invoke():
    from fastapi.testclient import TestClient
    from main import app

    client = TestClient(app)
    from app.config import get_settings
    headers = {"Authorization": f"Bearer {get_settings().mcp_auth_token}"}
    assert client.get("/v1/mcp/tools").status_code == 401
    r = client.get("/v1/mcp/tools", headers=headers)
    assert r.status_code == 200
    names = {t["name"] for t in r.json()["tools"]}
    assert {"query_devices", "report_defect", "create_work_order", "kb_search"} <= names

    r2 = client.post("/v1/mcp/invoke", headers=headers, json={"name": "kb_search", "arguments": {"query": "变压器温度", "topK": 2}})
    assert r2.status_code == 200
    assert r2.json()["ok"] is True

    r3 = client.post("/v1/mcp/invoke", headers=headers, json={"name": "no_such_tool", "arguments": {}})
    assert r3.json()["ok"] is False
