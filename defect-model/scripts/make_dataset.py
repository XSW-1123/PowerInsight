# -*- coding: utf-8 -*-
"""半合成配电设备缺陷数据集生成器。

背景：真实配电房缺陷照片涉敏、无法公开获取与再分发；公开电力巡检数据集
（绝缘子/输电线路）的类别体系与配电房业务缺陷不对应。

本脚本程序化渲染「配电房设备场景」（高压开关柜面板 / 干式变压器 body），
按业务缺陷枚举注入四类缺陷并输出 YOLO 格式标签：
    RUST             外壳/支架锈蚀
    OIL_LEAK         渗油漏油
    SWITCH_MISPLACE  开关/刀闸位置异常
    READING_ANOMALY  仪表读数异常

同时叠加随机光照、噪声、模糊、小角度旋转与遮挡条等增强，缩小合成-真实域差。
生成结果为标准 YOLO 检测数据集（images/ + labels/ + classes.txt），
可直接被 train.py 训练。固定随机种子保证可复现。
"""
import argparse
import json
import os
import random
from pathlib import Path

import cv2
import numpy as np

# 模型类别（小写）→ 系统缺陷枚举的映射，与 data.yaml 顺序一致
CLASSES = ["rust", "oil_leak", "switch_misplace", "meter_anomaly"]
# YOLO 类别 → 智巡电务系统 defectType 枚举
CLASS_TO_ENUM = {
    "rust": "RUST",
    "oil_leak": "OIL_LEAK",
    "switch_misplace": "SWITCH_MISPLACE",
    "meter_anomaly": "READING_ANOMALY",
}

IMG_W, IMG_H = 800, 600


def _clamp_box(x1, y1, x2, y2):
    return (max(0, int(x1)), max(0, int(y1)),
            min(IMG_W, int(x2)), min(IMG_H, int(y2)))


def _metal_texture(w, h, base_bgr, rng):
    """拉丝金属质感：底色 + 细横向噪声条纹。"""
    panel = np.full((h, w, 3), base_bgr, dtype=np.float32)
    stripes = rng.normal(0, 6, (h, w, 1)).astype(np.float32)
    panel = np.clip(panel + stripes, 0, 255).astype(np.uint8)
    return panel


def _draw_panel_face(img, ox, oy, w, h, rng):
    """开关柜面板：柜门、螺栓、指示灯、散热孔、把手槽。"""
    cv2.rectangle(img, (ox, oy), (ox + w, oy + h), (150, 150, 148), 2)
    cv2.rectangle(img, (ox + 6, oy + 6), (ox + w - 6, oy + h - 6), (168, 165, 160), -1)
    # 螺栓
    for bx in range(ox + 16, ox + w - 8, 46):
        for by in (oy + 14, oy + h - 14):
            cv2.circle(img, (bx, by), 4, (120, 120, 118), -1)
            cv2.circle(img, (bx, by), 2, (200, 200, 198), -1)
    # 指示灯排（绿/红）
    for i, lx in enumerate(range(ox + 26, ox + 150, 30)):
        color = (80, 200, 80) if (i + rng.randint(0, 2)) % 3 else (60, 60, 220)
        cv2.circle(img, (lx, oy + 40), 6, color, -1)
    # 散热孔栅格
    for sx in range(ox + w - 130, ox + w - 20, 14):
        cv2.rectangle(img, (sx, oy + h - 90), (sx + 6, oy + h - 30), (110, 110, 108), -1)
    # 把手槽位（正常开关把手画在槽内）
    slot_x, slot_y = ox + w // 2 - 14, oy + h // 2 - 40
    cv2.rectangle(img, (slot_x, slot_y), (slot_x + 28, slot_y + 80), (95, 95, 95), -1)
    cv2.putText(img, "I", (slot_x + 18, slot_y + 14), cv2.FONT_HERSHEY_SIMPLEX, 0.4, (220, 220, 220), 1)
    cv2.putText(img, "0", (slot_x + 18, slot_y + 76), cv2.FONT_HERSHEY_SIMPLEX, 0.4, (220, 220, 220), 1)
    return (slot_x, slot_y)


def _draw_transformer(img, ox, oy, w, h, rng):
    """干式变压器：本体 + 散热鳍片 + 套管 + 铭牌。"""
    cv2.rectangle(img, (ox, oy + h // 3), (ox + w, oy + h), (130, 128, 126), -1)
    for fx in range(ox + 12, ox + w - 12, 22):
        cv2.rectangle(img, (fx, oy + h // 3 + 10), (fx + 8, oy + h - 10), (110, 108, 106), -1)
    for bx in (ox + w // 4, ox + w // 2, ox + 3 * w // 4):
        cv2.ellipse(img, (bx, oy + h // 3), (16, 26), 0, 0, 360, (170, 168, 165), -1)
        cv2.ellipse(img, (bx, oy + h // 3 - 14), (9, 12), 0, 0, 360, (150, 148, 145), -1)
    cv2.rectangle(img, (ox + 18, oy + h // 3 + 18), (ox + 108, oy + h // 3 + 58), (200, 198, 196), -1)
    return (ox + w // 2, oy + h // 2)


def _rust_patch(img, cx, cy, rng, scale=1.0):
    """锈蚀：不规则橙棕斑块（多椭圆叠加 + 颜色抖动 + 深色边缘）。"""
    mask = np.zeros(img.shape[:2], np.uint8)
    for _ in range(rng.randint(6, 10)):
        ax = int(rng.uniform(8, 22) * scale)
        ay = int(rng.uniform(6, 16) * scale)
        dx = int(rng.uniform(-16, 16) * scale)
        dy = int(rng.uniform(-10, 10) * scale)
        cv2.ellipse(mask, (cx + dx, cy + dy), (ax, ay), rng.uniform(0, 180), 0, 360, 255, -1)
    region = img[mask > 0]
    if region.size:
        tinted = region.astype(np.float32)
        tinted[..., 0] *= rng.uniform(0.25, 0.45)   # B 降 → 偏橙棕
        tinted[..., 1] *= rng.uniform(0.55, 0.75)   # G 降
        tinted[..., 2] *= rng.uniform(0.9, 1.15)    # R 保持/增强
        img[mask > 0] = np.clip(tinted, 0, 255).astype(np.uint8)


def _oil_leak(img, cx, cy, rng):
    """渗漏油：暗色垂直油渍流挂 + 底部油池（半透明叠加）。"""
    overlay = img.copy()
    for _ in range(rng.randint(3, 5)):
        x0 = cx + rng.randint(-18, 18)
        length = rng.randint(30, 70)
        cv2.line(overlay, (x0, cy), (x0 + rng.randint(-4, 4), cy + length), (20, 25, 35), rng.randint(3, 6))
    cv2.ellipse(overlay, (cx, cy + 74), (rng.randint(22, 34), 10), 0, 0, 360, (18, 22, 30), -1)
    cv2.addWeighted(overlay, 0.75, img, 0.25, 0, img)


def _switch_misplace(img, slot_xy, rng):
    """开关/刀闸位置异常：把手脱离槽位、斜置并呈警示红色。"""
    sx, sy = slot_xy
    handle = img[max(0, sy - 6):sy + 90, max(0, sx - 16):sx + 44].copy()
    rows, cols = handle.shape[:2]
    center = (cols / 2, rows / 2)
    rotated = cv2.warpAffine(handle, cv2.getRotationMatrix2D(center, rng.uniform(35, 60), 1.0),
                             (cols, rows), borderMode=cv2.BORDER_CONSTANT, borderValue=(168, 165, 160))
    dx = rng.randint(18, 34)
    dy = rng.randint(-10, -2)
    dst_x0 = min(img.shape[1], max(0, sx - 16 + dx))
    dst_y0 = min(img.shape[0], max(0, sy - 6 + dy))
    h2, w2 = rotated.shape[:2]
    region = img[dst_y0:dst_y0 + h2, dst_x0:dst_x0 + w2]
    if region.shape[:2] == (h2, w2):
        img[dst_y0:dst_y0 + h2, dst_x0:dst_x0 + w2] = rotated
    cv2.rectangle(img, (sx - 16 + dx, sy - 6 + dy), (sx + 44 + dx, sy + 90 + dy), (50, 50, 230), 2)


def _meter(img, cx, cy, rng, anomaly):
    """仪表：表盘 + 刻度 + 读数；异常时读数红显、指针进红区。"""
    r = 34
    cv2.circle(img, (cx, cy), r + 4, (90, 90, 88), -1)
    cv2.circle(img, (cx, cy), r, (245, 245, 240), -1)
    for a in range(210, 331, 12):
        rad = np.deg2rad(a)
        cv2.line(img, (int(cx + 0.8 * r * np.cos(rad)), int(cy + 0.8 * r * np.sin(rad))),
                 (int(cx + 0.95 * r * np.cos(rad)), int(cy + 0.95 * r * np.sin(rad))), (60, 60, 60), 1)
    if anomaly:
        cv2.ellipse(img, (cx, cy), (int(r * 0.9), int(r * 0.9)), 0, -60, 20, (60, 60, 230), 3)
        needle_angle = rng.uniform(-50, -5)
        color = (60, 60, 230)
        text_color = (50, 50, 230)
    else:
        needle_angle = rng.uniform(120, 200)
        color = (40, 40, 40)
        text_color = (30, 30, 30)
    rad = np.deg2rad(needle_angle)
    cv2.line(img, (cx, cy), (int(cx + r * 0.85 * np.cos(rad)), int(cy + r * 0.85 * np.sin(rad))), color, 2)
    reading = rng.randint(120, 240) if not anomaly else rng.randint(430, 520)
    cv2.putText(img, str(reading), (cx - 26, cy + 26), cv2.FONT_HERSHEY_SIMPLEX, 0.45, text_color, 1)


def _augment(img, rng):
    """光照/噪声/模糊/小角度旋转增强，缩小合成-真实域差。"""
    gamma = rng.uniform(0.7, 1.35)
    lut = np.array([((i / 255.0) ** (1.0 / gamma)) * 255 for i in range(256)]).astype("uint8")
    img = cv2.LUT(img, lut)
    if rng.random() < 0.6:
        # 派生独立 NumPy 随机流：保持整体种子可复现，又用上向量化的高斯噪声
        nprng = np.random.default_rng(rng.randint(0, 2 ** 31))
        noise = nprng.normal(0, rng.uniform(4, 9), img.shape).astype(np.float32)
        img = np.clip(img.astype(np.float32) + noise, 0, 255).astype(np.uint8)
    if rng.random() < 0.4:
        k = rng.choice([3, 5])
        img = cv2.GaussianBlur(img, (k, k), 0)
    if rng.random() < 0.5:
        angle = rng.uniform(-2.5, 2.5)
        h, w = img.shape[:2]
        img = cv2.warpAffine(img, cv2.getRotationMatrix2D((w / 2, h / 2), angle, 1.0), (w, h),
                             borderMode=cv2.BORDER_REPLICATE)
    return img


def _yolo_line(cls_idx, box):
    x1, y1, x2, y2 = box
    xc = (x1 + x2) / 2 / IMG_W
    yc = (y1 + y2) / 2 / IMG_H
    bw = (x2 - x1) / IMG_W
    bh = (y2 - y1) / IMG_H
    return f"{cls_idx} {xc:.6f} {yc:.6f} {bw:.6f} {bh:.6f}"


def make_scene(rng, defect: str | None):
    """渲染一帧场景；返回 (图像, [YOLO 标签行])。defect=None 为正常样本。"""
    img = np.full((IMG_H, IMG_W, 3), rng.uniform(38, 70), dtype=np.float32).astype(np.uint8)
    labels = []
    kind = rng.choice(["panel", "transformer", "panel_transformer"])
    if defect in ("meter_anomaly", "switch_misplace") and kind == "transformer":
        # 仪表与开关把手只存在于含面板的场景
        kind = "panel"
    boxes = []

    if kind in ("panel", "panel_transformer"):
        ox, oy = rng.randint(30, 90), rng.randint(60, 130)
        w, h = rng.randint(420, 560), rng.randint(320, 400)
        slot = _draw_panel_face(img, ox, oy, w, h, rng)
        mx, my = ox + 190, oy + 52
        has_meter = kind == "panel" or rng.random() < 0.6
        if has_meter:
            _meter(img, mx, my, rng, anomaly=False)
        boxes.append(("panel", (ox, oy, ox + w, oy + h)))
        if kind == "panel_transformer":
            tx, ty = rng.randint(20, 120), rng.randint(360, 420)
            _draw_transformer(img, tx, ty, rng.randint(220, 300), rng.randint(150, 170), rng)
    else:
        tx, ty = rng.randint(60, 160), rng.randint(80, 150)
        w, h = rng.randint(420, 560), rng.randint(300, 380)
        _draw_transformer(img, tx, ty, w, h, rng)
        boxes.append(("body", (tx, ty, tx + w, ty + h)))
        mx = my = None

    if defect == "rust":
        target = boxes[rng.randrange(len(boxes))]
        b = target[1]
        cx = rng.randint(b[0] + 30, b[2] - 30)
        cy = rng.randint(b[1] + 30, b[3] - 30)
        _rust_patch(img, cx, cy, rng, scale=rng.uniform(0.8, 1.6))
        box = _clamp_box(cx - 42, cy - 30, cx + 42, cy + 30)
        labels.append(_yolo_line(CLASSES.index("rust"), box))
    elif defect == "oil_leak":
        b = boxes[0][1]
        cx = rng.randint(b[0] + 50, b[2] - 50)
        cy = rng.randint(b[1] + 60, b[1] + (b[3] - b[1]) // 2)
        _oil_leak(img, cx, cy, rng)
        box = _clamp_box(cx - 46, cy - 12, cx + 46, cy + 96)
        labels.append(_yolo_line(CLASSES.index("oil_leak"), box))
    elif defect == "switch_misplace":
        _switch_misplace(img, slot, rng)
        box = _clamp_box(slot[0] - 24, slot[1] - 14, slot[0] + 76, slot[1] + 100)
        labels.append(_yolo_line(CLASSES.index("switch_misplace"), box))
    elif defect == "meter_anomaly":
        _meter(img, mx, my, rng, anomaly=True)
        box = _clamp_box(mx - 40, my - 40, mx + 40, my + 40)
        labels.append(_yolo_line(CLASSES.index("meter_anomaly"), box))

    return _augment(img, rng), labels


def generate(out_dir: Path, n_train=520, n_val=70, n_test=70, seed=42) -> dict:
    rng = random.Random(seed)
    np_rng = np.random.default_rng(seed)
    stats = {c: 0 for c in CLASSES}
    stats["normal"] = 0

    splits = {"train": n_train, "val": n_val, "test": n_test}
    for split, count in splits.items():
        img_dir = out_dir / "images" / split
        lbl_dir = out_dir / "labels" / split
        img_dir.mkdir(parents=True, exist_ok=True)
        lbl_dir.mkdir(parents=True, exist_ok=True)
        for i in range(count):
            roll = rng.random()
            if roll < 0.24:
                defect = None
            else:
                defect = rng.choice(CLASSES)
            img, labels = make_scene(rng, defect)
            name = f"{split}-{i:05d}.jpg"
            cv2.imwrite(str(img_dir / name), img, [cv2.IMWRITE_JPEG_QUALITY, 92])
            (lbl_dir / (name.replace(".jpg", ".txt"))).write_text("\n".join(labels), encoding="utf-8")
            key = defect if defect else "normal"
            stats[key] += 1

    (out_dir / "classes.txt").write_text("\n".join(CLASSES), encoding="utf-8")
    (out_dir / "meta.json").write_text(json.dumps({
        "classes": CLASSES, "classToEnum": CLASS_TO_ENUM, "seed": seed,
        "splits": splits, "counts": stats, "imageSize": [IMG_W, IMG_H],
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    return stats


def make_demo_images(out_dir: Path, seed=7):
    """生成演示图集：每类缺陷 3 张 + 正常场景 2 张 + 红外伪彩 1 张。

    图集同时服务于三端：Java 后端 /api/demo/** 静态托管、YOLO 服务真实检测、
    全站巡检的「逐台调取照片分析」叙事——检测结果是真实模型输出，不是剧本。
    """
    rng = random.Random(seed)
    out_dir.mkdir(parents=True, exist_ok=True)
    made = []
    for defect, idxs in [("rust", ("rust-01", "rust-02", "rust-03")),
                         ("oil_leak", ("oil-01", "oil-02", "oil-03")),
                         ("switch_misplace", ("switch-01", "switch-02", "switch-03")),
                         ("meter_anomaly", ("meter-01", "meter-02", "meter-03"))]:
        for name in idxs:
            img, _ = make_scene(rng, defect)
            cv2.imwrite(str(out_dir / f"{name}.jpg"), img, [cv2.IMWRITE_JPEG_QUALITY, 95])
            made.append(f"{name}.jpg")
    for name in ("normal-01", "normal-02"):
        img, _ = make_scene(rng, None)
        cv2.imwrite(str(out_dir / f"{name}.jpg"), img, [cv2.IMWRITE_JPEG_QUALITY, 95])
        made.append(f"{name}.jpg")
    # 红外伪彩图：由正常场景生成灰度热场并套铁红伪彩
    img, _ = make_scene(rng, None)
    gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY).astype(np.float32)
    heat = gray + rng.uniform(45, 70)  # 造一个显著热点
    cx, cy = rng.randint(200, 600), rng.randint(150, 450)
    cv2.circle(heat, (cx, cy), rng.randint(26, 40), 255, -1)
    heat = cv2.GaussianBlur(heat, (31, 31), 0)
    norm = cv2.normalize(heat, None, 0, 255, cv2.NORM_MINMAX).astype(np.uint8)
    ir = cv2.applyColorMap(norm, cv2.COLORMAP_JET)
    cv2.circle(ir, (cx, cy), 42, (255, 255, 255), 1)
    cv2.putText(ir, "38.6C", (cx + 8, cy - 8), cv2.FONT_HERSHEY_SIMPLEX, 0.45, (255, 255, 255), 1)
    cv2.imwrite(str(out_dir / "ir-01.jpg"), ir, [cv2.IMWRITE_JPEG_QUALITY, 95])
    made.append("ir-01.jpg")
    return made


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="生成半合成配电设备缺陷数据集（YOLO 格式）")
    parser.add_argument("--out", default=str(Path(__file__).resolve().parents[1] / "dataset"))
    parser.add_argument("--train", type=int, default=520)
    parser.add_argument("--val", type=int, default=70)
    parser.add_argument("--test", type=int, default=70)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--demo-dir", default="")
    args = parser.parse_args()

    stats = generate(Path(args.out), args.train, args.val, args.test, args.seed)
    print("数据集生成完成：", json.dumps(stats, ensure_ascii=False))
    if args.demo_dir:
        demo = make_demo_images(Path(args.demo_dir))
        print("演示图生成完成：", demo)
