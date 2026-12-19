# 缺陷检测推理服务（YOLOv8 微调）

面向配电设备缺陷的**自研目标检测模块**：半合成数据集构建 → COCO 预训练
YOLOv8n 微调 → 独立推理服务（含取证标注图）。与 ai-service 的多模态大模型
视觉、红外测温热点分析共同构成「三通道视觉体系」：

| 通道 | 定位 | 依赖 | 延迟 |
|---|---|---|---|
| YOLOv8 微调模型（本模块） | 私有化毫秒级检测 + 检测框取证 | GPU/CPU，权重随包 | ~15ms |
| 多模态大模型（ai-service） | 任意真实照片的开放识别兜底 | LLM 密钥 | 秒级 |
| 红外热点分析（ai-service） | 伪彩热图热点定位 + 相对温差判据分级 | 纯 OpenCV，离线 | ~ms |

## 快速开始

```bash
# 1) 安装依赖（国内建议 tuna 源；本机需 CUDA 版 torch 才能训 GPU）
pip install -r requirements.txt -i https://pypi.tuna.tsinghua.edu.cn/simple

# 2) 生成半合成数据集（默认 520/70/70，固定种子可复现）+ 演示图
python scripts/make_dataset.py --demo-dir ../backend/src/main/resources/demo

# 3) 微调（RTX 5060 Ti 约 5 分钟；CPU 亦可但更慢）
python scripts/train.py --epochs 40 --batch 16
#    → weights/best.pt + weights/metrics.json

# 4) 启动推理服务（8501）
python app/service.py

# 5)（可选）导出 ONNX 供边缘部署
python scripts/export_onnx.py
```

## 与系统集成

- ai-service `.env` 打开 `DEFECT_MODEL_ENABLED=true`、
  `DEFECT_MODEL_URL=http://127.0.0.1:8501/predict` 后，`/v1/detect`
  与 Agent 工具链自动优先调用本服务；
- 服务返回 `results`（逐框缺陷类型/置信度/坐标）与 `evidenceUrl`
  （取证标注图，`evidence/` 目录静态托管）；
- 演示图集由数据集生成器同步产出并随 Java 后端发布（`/api/demo/*.jpg`，
  免登录静态资源），前端粘贴图片地址即可演示真实检测。

## 当前训练指标（weights/metrics.json）

- 设备：NVIDIA RTX 5060 Ti，40 epochs，imgsz 640，seed 42
- mAP@0.5 = **0.995**，mAP@0.5:0.95 = 0.809，Precision = 0.994，Recall = 1.0
- 验证集为同分布半合成样本；对真实照片由多模态大模型通道兜底并交叉复核

## 数据与类别说明（如实声明）

真实配电房缺陷照片涉敏、无法公开获取与再分发；公开电力巡检数据集
（绝缘子/输电线路）类别体系与配电房业务缺陷不对应。因此本模块构建
**半合成训练集**：程序化渲染配电房设备场景（开关柜面板/干式变压器），
按业务缺陷枚举注入四类缺陷（锈蚀/渗漏油/开关错位/仪表读数异常），
并叠加光照、噪声、模糊、小角度旋转等增强缩小合成-真实域差。
类别到系统枚举的映射见 `scripts/make_dataset.py::CLASS_TO_ENUM`。
