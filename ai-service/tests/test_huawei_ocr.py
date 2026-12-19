"""华为云 OCR 签名与读数提取测试（不依赖真实 AK/SK）。"""
import hashlib
import hmac
from datetime import datetime, timezone

from app.tools import huawei_ocr


def _sign_with_fixed_time(url, body, ak, sk):
    """固定时间戳后调用签名，保证可复现断言。"""
    fixed = datetime(2026, 10, 25, 12, 0, 0, tzinfo=timezone.utc)

    class _FakeDT(datetime):
        @classmethod
        def now(cls, tz=None):
            return fixed

    orig = huawei_ocr.datetime
    huawei_ocr.datetime = _FakeDT
    try:
        return huawei_ocr.sign_request("POST", url, body, ak, sk,
                                       extra_headers={"Content-Type": "application/json"})
    finally:
        huawei_ocr.datetime = orig


def test_sign_request_structure():
    headers = _sign_with_fixed_time(
        "https://ocr.cn-north-4.myhuaweicloud.com/v2/demo/ocr/general-text",
        '{"image":"xx"}', "AK-TEST", "SK-TEST")
    assert headers["X-Sdk-Date"] == "20261025T120000Z"
    auth = headers["Authorization"]
    assert auth.startswith("SDK-HMAC-SHA256 Access=AK-TEST, ")
    assert "SignedHeaders=content-type;host;x-sdk-date" in auth
    assert "Signature=" in auth


def test_sign_request_matches_reference_implementation():
    """用独立实现重算签名，锁定签名算法正确性（防回归）。"""
    url = "https://ocr.cn-north-4.myhuaweicloud.com/v2/demo/ocr/general-text"
    body = '{"image":"xx"}'
    headers = _sign_with_fixed_time(url, body, "AK-TEST", "SK-TEST")
    # 独立重算 CanonicalRequest → StringToSign → HMAC
    signed = "content-type;host;x-sdk-date"
    canonical = "\n".join([
        "POST", "/v2/demo/ocr/general-text", "",
        f"content-type:application/json\nhost:ocr.cn-north-4.myhuaweicloud.com\n"
        f"x-sdk-date:20261025T120000Z\n",
        signed, hashlib.sha256(body.encode()).hexdigest(),
    ])
    sts = "\n".join(["SDK-HMAC-SHA256", "20261025T120000Z",
                     hashlib.sha256(canonical.encode()).hexdigest()])
    expected = hmac.new(b"SK-TEST", sts.encode(), hashlib.sha256).hexdigest()
    assert headers["Authorization"].endswith(f"Signature={expected}")


def test_extract_meter_reading():
    ocr = {"result": {"blocks": [
        {"words": [{"word": "kWh"}, {"word": "380.5A"}, {"word": "SET 22/10/25"}]},
        {"words": [{"word": "88"}]},
    ]}}
    assert huawei_ocr.extract_meter_reading(ocr) == 380.5


def test_recognize_text_disabled_returns_none(monkeypatch):
    from app.config import get_settings
    monkeypatch.setattr(type(get_settings()), "ocr_enabled", property(lambda self: False))
    assert huawei_ocr.recognize_text(b"xx") is None
