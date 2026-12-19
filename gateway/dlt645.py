"""DL/T 645-2007 多功能电能表只读采集。

现场使用 RS485/红外串口时依赖 pyserial；本模块也可只做帧编码/解码，供
网关自检和单元测试，无硬件也能验证协议实现。

约定：
- 地址 6 字节 BCD，低字节在前；广播地址 0x99 不使用。
- 读数据控制码 0x11，响应 0x91；数据标识与数据域字节均减 0x33 还原。
- 电能量 BCD 默认 2 位小数（由配置 decimal_digits 覆盖）。
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Optional


class Dlt645Error(RuntimeError):
    pass


def _bcd_bytes(address: str) -> bytes:
    digits = "".join(ch for ch in address if ch.isdigit())
    if len(digits) != 12:
        raise Dlt645Error("表地址必须为 12 位 BCD 数字")
    raw = bytes(int(digits[i:i + 2], 16) for i in range(0, 12, 2))
    return raw[::-1]  # 低字节在前


def _checksum(frame_without_cs: bytes) -> int:
    return sum(frame_without_cs) & 0xFF


def build_read_frame(address: str, data_id: str = "00010000") -> bytes:
    """构造读当前正向有功总电能帧，data_id 为 4 字节十六进制标识。"""
    di = bytes.fromhex(data_id)
    if len(di) != 4:
        raise Dlt645Error("数据标识必须为 8 位十六进制")
    data = bytes((b + 0x33) & 0xFF for b in di[::-1])
    body = bytes([0x68]) + _bcd_bytes(address) + bytes([0x68, 0x11, len(data)]) + data
    return body + bytes([_checksum(body), 0x16])


def parse_read_response(frame: bytes) -> tuple[bytes, bytes]:
    """返回 (数据标识原始字节, 数据原始字节)，均已减 0x33。"""
    if len(frame) < 12 or frame[0] != 0x68 or frame[7] != 0x68:
        raise Dlt645Error("帧头不是 68H ... 68H")
    if frame[-1] != 0x16:
        raise Dlt645Error("帧结束符不是 16H")
    control = frame[8]
    if control & 0x40:
        raise Dlt645Error(f"电表返回异常响应，控制码 0x{control:02X}")
    if control != 0x91:
        raise Dlt645Error(f"非读数据应答，控制码 0x{control:02X}")
    length = frame[9]
    payload = frame[10:10 + length]
    if len(payload) != length:
        raise Dlt645Error("数据域长度不完整")
    if _checksum(frame[:-2]) != frame[-2]:
        raise Dlt645Error("校验码错误")
    raw = bytes((b - 0x33) & 0xFF for b in payload)
    if len(raw) < 5:
        raise Dlt645Error("应答数据不足：至少包含 4 字节数据标识 + 数值")
    return raw[:4], raw[4:]


def decode_bcd_energy(data: bytes, decimal_digits: int = 2) -> float:
    """DL/T645 数值为低字节在前的压缩 BCD；默认两位小数。"""
    if not data:
        raise Dlt645Error("数值为空")
    digits = ""
    for b in reversed(data):
        high, low = (b >> 4) & 0x0F, b & 0x0F
        if high > 9 or low > 9:
            raise Dlt645Error("不是合法 BCD 数值")
        digits += f"{high}{low}"
    if decimal_digits < 0 or decimal_digits > len(digits):
        raise Dlt645Error("小数位数非法")
    if decimal_digits == 0:
        return float(int(digits))
    return int(digits) / (10 ** decimal_digits)


@dataclass
class Dlt645Meter:
    address: str
    port: str = "COM3"
    baudrate: int = 2400
    timeout: float = 2.0
    data_id: str = "00010000"
    decimal_digits: int = 2

    def read_energy_kwh(self) -> float:
        try:
            import serial  # type: ignore
        except ImportError as exc:  # pragma: no cover - 仅现场需要
            raise Dlt645Error("未安装 pyserial，无法访问 RS485 串口；请 pip install pyserial") from exc
        frame = build_read_frame(self.address, self.data_id)
        with serial.Serial(self.port, self.baudrate, timeout=self.timeout) as conn:
            conn.reset_input_buffer()
            conn.write(frame)
            response = conn.read(256)
        if not response:
            raise Dlt645Error("电表无应答（检查地址、波特率、接线与表内协议版本）")
        _, data = parse_read_response(response)
        return decode_bcd_energy(data, self.decimal_digits)


def parse_energy_response(frame: bytes, decimal_digits: int = 2) -> float:
    _, data = parse_read_response(frame)
    return decode_bcd_energy(data, decimal_digits)