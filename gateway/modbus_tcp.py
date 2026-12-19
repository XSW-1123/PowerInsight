"""Modbus TCP 客户端（仅实现现场遥测需要的只读功能）。

依据 Modbus Application Protocol V1.1b：
- MBAP 7 字节：事务号(2) + 协议号(2,必须0) + 长度(2) + 单元号(1)
- 功能码 0x03 读保持寄存器，0x04 读输入寄存器
- 寄存器大端；32 位量存在“高字在前/低字在前”两种厂商实现，配置显式选择

不依赖 pymodbus，便于在隔离的现场网段最小化部署；写入功能码一律不实现。
"""
from __future__ import annotations

import socket
import struct
from dataclasses import dataclass
from typing import List, Sequence


class ModbusError(RuntimeError):
    pass


@dataclass(frozen=True)
class ModbusPoint:
    name: str
    unit_id: int
    function: int
    address: int
    data_type: str = "uint16"
    word_order: str = "big"  # 32 位：big=高字在前，little=低字在前
    scale: float = 1.0
    offset: float = 0.0
    metric: str = "ACTIVE_POWER"
    unit: str = "kW"

    @property
    def register_count(self) -> int:
        return 2 if self.data_type in ("uint32", "int32", "float32") else 1


def build_request(transaction_id: int, unit_id: int, function: int,
                  address: int, count: int) -> bytes:
    if function not in (0x03, 0x04):
        raise ModbusError("仅允许只读功能码 0x03/0x04")
    if not 1 <= count <= 125:
        raise ModbusError("寄存器数量必须在 1~125")
    if not 0 <= address <= 0xFFFF:
        raise ModbusError("寄存器地址必须在 0~65535")
    pdu = struct.pack(">BHH", function, address, count)
    return struct.pack(">HHHB", transaction_id & 0xFFFF, 0, len(pdu) + 1, unit_id) + pdu


def parse_response(frame: bytes, transaction_id: int, unit_id: int, function: int) -> bytes:
    if len(frame) < 9:
        raise ModbusError("响应帧过短")
    tid, pid, length, uid = struct.unpack(">HHHB", frame[:7])
    if tid != (transaction_id & 0xFFFF):
        raise ModbusError("事务号不匹配")
    if pid != 0:
        raise ModbusError("协议标识必须为 0")
    if uid != unit_id:
        raise ModbusError("单元号不匹配")
    if length != len(frame) - 6:
        raise ModbusError("MBAP 长度与帧长不一致")
    fc = frame[7]
    if fc == (function | 0x80):
        code = frame[8] if len(frame) > 8 else 0xFF
        raise ModbusError(f"Modbus 异常响应 0x{code:02X}")
    if fc != function:
        raise ModbusError("功能码不匹配")
    byte_count = frame[8]
    data = frame[9:]
    if byte_count != len(data):
        raise ModbusError("字节计数与数据长度不一致")
    if byte_count % 2 != 0:
        raise ModbusError("寄存器数据必须为偶数字节")
    return data


def decode_registers(data: bytes, data_type: str, word_order: str = "big") -> float:
    if data_type == "uint16":
        return float(struct.unpack(">H", data[:2])[0])
    if data_type == "int16":
        return float(struct.unpack(">h", data[:2])[0])
    if len(data) < 4:
        raise ModbusError("32 位量需要 4 字节")
    raw = data[:4]
    if word_order == "little":
        raw = raw[2:4] + raw[0:2]
    if data_type == "uint32":
        return float(struct.unpack(">I", raw)[0])
    if data_type == "int32":
        return float(struct.unpack(">i", raw)[0])
    if data_type == "float32":
        return float(struct.unpack(">f", raw)[0])
    raise ModbusError(f"不支持的数据类型：{data_type}")


class ModbusTcpClient:
    def __init__(self, host: str, port: int = 502, timeout: float = 2.0):
        self.host = host
        self.port = port
        self.timeout = timeout
        self._tid = 0

    def _next_tid(self) -> int:
        self._tid = (self._tid + 1) & 0xFFFF
        return self._tid

    def read_registers(self, point: ModbusPoint) -> float:
        tid = self._next_tid()
        count = point.register_count
        request = build_request(tid, point.unit_id, point.function, point.address, count)
        with socket.create_connection((self.host, self.port), timeout=self.timeout) as sock:
            sock.sendall(request)
            # MBAP 7 字节；后续长度上限 260 字节
            header = _recv_exact(sock, 7)
            _, _, length, _ = struct.unpack(">HHHB", header)
            body = _recv_exact(sock, length - 1)
        data = parse_response(header + body, tid, point.unit_id, point.function)
        return decode_registers(data, point.data_type, point.word_order) * point.scale + point.offset

    def read_points(self, points: Sequence[ModbusPoint]) -> List[tuple]:
        rows = []
        for point in points:
            value = self.read_registers(point)
            rows.append((point, value))
        return rows


def _recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = b""
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ModbusError("连接被对端关闭")
        buf += chunk
    return buf