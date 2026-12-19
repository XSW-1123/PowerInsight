# -*- coding: utf-8 -*-
"""YOLOv8 缺陷检测微调训练。

在 COCO 预训练 yolov8n 基础上，用 make_dataset.py 生成的半合成
配电设备缺陷数据集微调；GPU/CPU 自动选择。训练完成把最优权重复制到
weights/best.pt，并把评估指标写入 weights/metrics.json（供答辩展示）。

运行：
    python scripts/train.py --epochs 40 --batch 16
"""
import argparse
import json
import shutil
from pathlib import Path

import torch
from ultralytics import YOLO

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=40)
    parser.add_argument("--batch", type=int, default=16)
    parser.add_argument("--imgsz", type=int, default=640)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    device = 0 if torch.cuda.is_available() else "cpu"
    print(f"训练设备：{'CUDA ' + torch.cuda.get_device_name(0) if device == 0 else 'CPU'}")

    model = YOLO(str(ROOT / "weights" / "yolov8n.pt"))
    results = model.train(
        data=str(ROOT / "data.yaml"),
        epochs=args.epochs,
        batch=args.batch,
        imgsz=args.imgsz,
        device=device,
        seed=args.seed,
        deterministic=True,
        project=str(ROOT / "runs"),
        name="defect-exp",
        patience=12,
        verbose=True,
    )

    # 取最优权重落位 + 汇总指标
    best = Path(results.save_dir) / "weights" / "best.pt"
    dst = ROOT / "weights" / "best.pt"
    shutil.copy2(best, dst)

    metrics = results.results_dict  # keys: mAP50(B), mAP50-95(B), precision, recall ...
    summary = {
        "device": "cuda" if device == 0 else "cpu",
        "epochs": args.epochs,
        "imgsz": args.imgsz,
        "pretrained": "yolov8n(COCO)",
        "mAP50": round(float(metrics.get("metrics/mAP50(B)", 0)), 4),
        "mAP50_95": round(float(metrics.get("metrics/mAP50-95(B)", 0)), 4),
        "precision": round(float(metrics.get("metrics/precision(B)", 0)), 4),
        "recall": round(float(metrics.get("metrics/recall(B)", 0)), 4),
    }
    (ROOT / "weights" / "metrics.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print("训练完成：", json.dumps(summary, ensure_ascii=False))
    print("最优权重：", dst)


if __name__ == "__main__":
    main()
