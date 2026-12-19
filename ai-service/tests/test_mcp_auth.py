from app.mcp_auth import READ_SCOPE, WRITE_SCOPE, authorize, required_scope


class FakeSettings:
    mcp_read_token = "read-token"
    mcp_write_token = "write-token"


def test_write_tool_requires_write_scope():
    assert required_scope("/v1/mcp/invoke", "POST", {"name": "report_defect"}) == WRITE_SCOPE
    assert required_scope("/v1/mcp", "POST",
                          {"method": "tools/call", "params": {"name": "create_work_order"}}) == WRITE_SCOPE
    assert required_scope("/v1/mcp", "POST",
                          {"method": "tools/call", "params": {"name": "query_devices"}}) == READ_SCOPE


def test_read_token_cannot_call_write_tool():
    allowed, scope, failure = authorize(
        FakeSettings(), "/v1/mcp/invoke", "POST", {"name": "report_defect"},
        "Bearer read-token", "")
    assert not allowed
    assert scope == WRITE_SCOPE
    assert failure == "insufficient_scope"


def test_write_token_can_read_and_write():
    for name in ("query_devices", "report_defect"):
        allowed, _, failure = authorize(
            FakeSettings(), "/v1/mcp/invoke", "POST", {"name": name}, "Bearer write-token", "")
        assert allowed and failure == "allowed"


def test_unknown_token_is_401():
    allowed, _, failure = authorize(FakeSettings(), "/v1/mcp/tools", "GET", None, "Bearer bad", "")
    assert not allowed and failure == "unauthorized"


def test_service_token_channel_is_still_supported():
    allowed, _, failure = authorize(FakeSettings(), "/v1/mcp/tools", "GET", None, "", "read-token")
    assert allowed and failure == "allowed"