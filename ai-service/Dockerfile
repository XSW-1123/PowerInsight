# Python AI 微服务镜像
FROM python:3.11-slim
WORKDIR /app

# 使用国内镜像加速（华为云 ECS 上可保留）
RUN pip config set global.index-url https://repo.huaweicloud.com/repository/pypi/simple/ \
    && pip config set global.trusted-host repo.huaweicloud.com

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY . .

EXPOSE 8000
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8000"]