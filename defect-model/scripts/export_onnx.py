# -*- coding: utf-8 -*-
"""把微调后的 best.pt 导出为 ONNX（可选）。

ONNX + onnxruntime 推理无需完整 torch 环境，适合边缘设备/低配服务器部署
（答辩可讲「模型轻量化与边缘部署路径」）。service.py 优先加载 best.pt；
如需切换 ONNX 推理，把导出产物放入 weights/ 并自行替换加载逻辑，
或直接用 ultralytics 的 YOLO('best.onnx') 接口（自动走 onnxruntime）。

运行：python scripts/export_onnx.py
"""
from pathlib import Path

from ultralytics import YOLO

ROOT = Path(__file__).resolve().parents[1]


def main():
    best = ROOT / "weights" / "best.pt"
    if not best.exists():
        raise SystemExit("未找到 weights/best.pt，请先训练")
    model = YOLO(str(best))
    onnx_path = model.export(format="onnx", imgsz=640, dynamic=False, simplify=True)
    print("ONNX 导出完成：", onnx_path)


if __name__ == "__main__":
    main()
