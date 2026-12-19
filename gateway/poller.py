"""现场网关轮询器：Modbus TCP / DL/T645 → Java 后端 /telemetry/ingest。

安全约束：
- 只使用只读功能码（Modbus 03/04），不实现任何写线圈/写寄存器；
- 业务后端必须用 X-Service-Token 认证；
- 每条记录带现场采集时间和稳定序列号，后端负责 SHA-256 幂等、量程与质量隔离；
- 采集失败不伪造数值，只记录错误并以非零退出码提示运维。

用法：
  python -m gateway.poller --config gateway/config.json --once
  python -m gateway.poller --config gateway/config.json --loop
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from datetime import datetime
from typing import Any, Dict, List, Tuple

from gateway.dlt645 import Dlt645Meter
from gateway.modbus_tcp import ModbusPoint, ModbusTcpClient


@dataclass
class PublishResult:
    accepted: int
    duplicates: int
    rejected: int
    errors: List[str]


def load_config(path: str) -> Dict[str, Any]:
    with open(path, "r", encoding="utf-8") as fh:
        cfg = json.load(fh)
    for key in ("gatewayId", "apiBase", "serviceToken", "roomCode"):
        if not str(cfg.get(key, "")).strip():
            raise ValueError(f"配置缺少 {key}")
    if not cfg.get("modbus", {}).get("points") and not cfg.get("dlt645"):
        raise ValueError("至少配置一个 Modbus 点或 DL/T645 电表")
    return cfg


def _reading(device_id: int, room: str, metric: str, unit: str,
             value: float, when: str, sequence: str) -> Dict[str, Any]:
    return {
        "deviceId": device_id,
        "roomCode": room,
        "metric": metric,
        "metricValue": round(float(value), 6),
        "unit": unit,
        "collectedAt": when,
        "sequenceNo": sequence,
    }


def collect(cfg: Dict[str, Any]) -> Tuple[List[Dict[str, Any]], List[str]]:
    rows: List[Dict[str, Any]] = []
    errors: List[str] = []
    meter = ModbusTcpClient(cfg["modbus"].get("host", ""), int(cfg["modbus"].get("port", 502)),
                           float(cfg["modbus"].get("timeoutSeconds", 2))) if cfg.get("modbus", {}).get("points") else None
    points = cfg.get("modbus", {}).get("points", [])
    if meter and points:
        parsed = [
            ModbusPoint(
                name=f"{p.get('deviceId')}:{p.get('metric')}:{p.get('address')}",
                unit_id=int(p.get("unitId", 1)), function=int(p.get("function", 3)),
                address=int(p["address"]), data_type=str(p.get("dataType", "uint16")),
                word_order=str(p.get("wordOrder", "big")), scale=float(p.get("scale", 1)),
                offset=float(p.get("offset", 0)), metric=str(p.get("metric", "ACTIVE_POWER")),
                unit=str(p.get("unit", "kW")),
            ) for p in points
        ]
        for p, point in zip(points, parsed):
            try:
                value = meter.read_registers(point)
                when = datetime.now().replace(microsecond=0).isoformat()
                seq = f"{cfg['gatewayId']}:{p.get('deviceId')}:{point.metric}:{when}"
                rows.append(_reading(int(p["deviceId"]), cfg["roomCode"], point.metric,
                                     point.unit, value, when, seq))
            except Exception as exc:  # noqa: BLE001 - 单点失败不能阻断其他测点
                errors.append(f"Modbus {p.get('deviceId')}/{p.get('metric')}: {exc}")
    for m in cfg.get("dlt645", []):
        try:
            value = Dlt645Meter(
                address=str(m["address"]), port=str(m.get("port", "COM3")),
                baudrate=int(m.get("baudrate", 2400)), timeout=float(m.get("timeoutSeconds", 2)),
                data_id=str(m.get("dataId", "00010000")),
                decimal_digits=int(m.get("decimalDigits", 2)),
            ).read_energy_kwh()
            when = datetime.now().replace(microsecond=0).isoformat()
            seq = f"{cfg['gatewayId']}:{m['deviceId']}:ENERGY:{when}"
            rows.append(_reading(int(m["deviceId"]), cfg["roomCode"], "ENERGY",
                                 m.get("unit", "kWh"), value, when, seq))
        except Exception as exc:  # noqa: BLE001
            errors.append(f"DL/T645 {m.get('address')}: {exc}")
    return rows, errors


def publish(cfg: Dict[str, Any], rows: List[Dict[str, Any]]) -> PublishResult:
    if not rows:
        return PublishResult(0, 0, 0, [])
    url = cfg["apiBase"].rstrip("/") + "/telemetry/ingest?sourceRef=" + cfg["gatewayId"]
    data = json.dumps(rows, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=data, method="POST", headers={
        "Content-Type": "application/json",
        "X-Service-Token": cfg["serviceToken"],
    })
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            body = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        text = exc.read().decode("utf-8", errors="replace")[:500]
        raise RuntimeError(f"业务后端拒绝：HTTP {exc.code} {text}") from exc
    if body.get("code") != 0:
        raise RuntimeError(f"业务后端返回失败：{body.get('message')}")
    payload = body.get("data") or {}
    return PublishResult(int(payload.get("accepted", 0)), int(payload.get("duplicates", 0)),
                         int(payload.get("rejected", 0)), list(payload.get("errors") or []))


def run_once(cfg: Dict[str, Any]) -> int:
    rows, errors = collect(cfg)
    for err in errors:
        print(f"[FAIL] {err}", file=sys.stderr)
    if rows:
        result = publish(cfg, rows)
        print(json.dumps({"collected": len(rows), "accepted": result.accepted,
                          "duplicates": result.duplicates, "rejected": result.rejected,
                          "errors": result.errors, "collectErrors": errors}, ensure_ascii=False))
    else:
        print(json.dumps({"collected": 0, "errors": errors}, ensure_ascii=False))
    return 1 if errors or not rows else 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="配电房真实遥测网关")
    parser.add_argument("--config", required=True)
    parser.add_argument("--once", action="store_true")
    args = parser.parse_args(argv)
    cfg = load_config(args.config)
    if args.once:
        return run_once(cfg)
    interval = max(5, int(cfg.get("pollIntervalSeconds", 60)))
    while True:
        try:
            run_once(cfg)
        except Exception as exc:  # noqa: BLE001 - 守护进程继续，但打印错误
            print(f"[FAIL] 轮询异常：{exc}", file=sys.stderr)
        time.sleep(interval)


if __name__ == "__main__":
    raise SystemExit(main())