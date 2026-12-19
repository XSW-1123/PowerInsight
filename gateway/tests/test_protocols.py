import struct

import pytest

from gateway.dlt645 import Dlt645Error, build_read_frame, decode_bcd_energy, parse_energy_response
from gateway.modbus_tcp import ModbusError, build_request, decode_registers, parse_response


def test_modbus_read_holding_registers_request_uses_big_endian_mbap():
    frame = build_request(1, 1, 3, 0x006B, 3)
    assert frame == bytes.fromhex("0001000000060103006B0003")


def test_modbus_float32_big_and_word_swapped():
    data = bytes.fromhex("41480000")
    assert decode_registers(data, "float32", "big") == pytest.approx(12.5)
    swapped = bytes.fromhex("00004148")
    assert decode_registers(swapped, "float32", "little") == pytest.approx(12.5)


def test_modbus_response_validates_transaction_and_exception():
    frame = bytes.fromhex("00010000000701030441480000")
    data = parse_response(frame, 1, 1, 3)
    assert decode_registers(data, "float32") == pytest.approx(12.5)
    with pytest.raises(ModbusError):
        parse_response(bytes.fromhex("000200000003018302"), 1, 1, 3)
    with pytest.raises(ModbusError):
        build_request(1, 1, 6, 0, 1)  # 禁止写寄存器


def test_dlt645_read_frame_and_bcd_energy_response():
    request = build_read_frame("000000000001", "00010000")
    assert request[0] == 0x68 and request[-1] == 0x16
    assert request[-6:-2] == bytes.fromhex("33333433")  # DI 低字节在前并 +0x33
    # 构造 123.45 kWh 响应：数值压缩 BCD 低字节在前 = 45 23 01
    payload = bytes.fromhex("33333433785634")
    body = bytes.fromhex("68") + bytes.fromhex("010000000000") + bytes([0x68, 0x91, len(payload)]) + payload
    frame = body + bytes([sum(body) & 0xFF, 0x16])
    assert parse_energy_response(frame) == pytest.approx(123.45)


def test_dlt645_rejects_bad_checksum():
    frame = bytes.fromhex("68010000000000689107333334337856340016")
    with pytest.raises(Dlt645Error):
        parse_energy_response(frame)


def test_bcd_energy_requires_valid_digits():
    with pytest.raises(Dlt645Error):
        decode_bcd_energy(bytes.fromhex("FA"))