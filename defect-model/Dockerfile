# 缺陷检测推理服务（容器内 CPU 推理；GPU 主机可用 nvidia 运行时提速）
FROM python:3.11-slim

ENV PYTHONUNBUFFERED=1 \
    PIP_INDEX_URL=https://pypi.tuna.tsinghua.edu.cn/simple \
    PIP_DEFAULT_TIMEOUT=120

WORKDIR /app

# 先装依赖（利用层缓存；torch/ultralytics 体积较大）
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

# 代码与训练好的权重一并打入镜像，启动即用
COPY app/ ./app/
COPY weights/ ./weights/

EXPOSE 8501
CMD ["python", "app/service.py"]
