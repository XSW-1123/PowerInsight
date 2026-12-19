"""图片相对路径归一测试：/api/ 前缀不得被拼成 /api/api/。"""
from app.tools.vision import _absolute_url

BASE = "http://localhost:8080/api"


def test_api_prefixed_path_not_doubled():
    assert _absolute_url("/api/demo/rust-01.jpg", BASE) == "http://localhost:8080/api/demo/rust-01.jpg"


def test_upload_path_resolves_against_api_base():
    assert _absolute_url("/api/upload/files/202610/abc.jpg", BASE) == \
        "http://localhost:8080/api/upload/files/202610/abc.jpg"


def test_absolute_and_data_urls_pass_through():
    assert _absolute_url("https://obs.example.com/x.jpg", BASE) == "https://obs.example.com/x.jpg"
    assert _absolute_url("data:image/jpeg;base64,xx", BASE) == "data:image/jpeg;base64,xx"


def test_bare_relative_path_gets_api_base():
    assert _absolute_url("demo/rust-01.jpg", BASE) == "http://localhost:8080/api/demo/rust-01.jpg"
