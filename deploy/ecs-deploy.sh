#!/usr/bin/env bash
# =============================================================
# 华为云 ECS 部署脚本
#   用法: bash deploy/ecs-deploy.sh [test|prod]
# 前置: 目标服务器已安装 docker 与 docker compose 插件
# =============================================================
set -euo pipefail

ENV_NAME="${1:-test}"
PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
COMPOSE_FILE="$PROJECT_DIR/deploy/docker-compose.yml"

echo "=============================================="
echo " 智巡电务 · 部署到华为云 ECS  (环境: $ENV_NAME)"
echo " 项目目录: $PROJECT_DIR"
echo "=============================================="

if ! command -v docker >/dev/null 2>&1; then
  echo "[ERROR] 未检测到 docker，请先在 ECS 上安装 Docker。"
  echo "        参考: yum install -y docker && systemctl enable --now docker"
  exit 1
fi

# 1) 拉取最新代码（ECS 上以 git 拉取，或由 CodeArts 流水线预先同步）
if [ -d "$PROJECT_DIR/.git" ]; then
  echo "[1/4] 拉取最新代码..."
  git -C "$PROJECT_DIR" pull --ff-only || echo "  (跳过 git 更新)"
else
  echo "[1/4] 非 git 目录，跳过代码更新"
fi

# 2) 构建镜像
echo "[2/4] 构建镜像..."
docker compose -f "$COMPOSE_FILE" build

# 3) 启动/更新服务
echo "[3/4] 启动服务..."
docker compose -f "$COMPOSE_FILE" up -d

# 4) 健康检查
echo "[4/4] 健康检查..."
sleep 15
docker compose -f "$COMPOSE_FILE" ps

echo ""
echo "部署完成！访问入口："
echo "  前端:      http://<ECS公网IP>/"
echo "  后端 API:  http://<ECS公网IP>:8080/api/dashboard/health"
echo "  AI 服务:   http://<ECS公网IP>:8000/v1/health"
echo ""
echo "提示：请在华为云安全组放通 80 / 8080 / 8000 端口。"