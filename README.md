# PowerInsight · 智巡电务

面向校园配电房的智能运维 Agent 系统。一句话驱动「巡检 → 识别 → 诊断 → 开单 → 归档」闭环。

## 核心能力

- 三通道视觉：YOLOv8 微调（mAP50 = 0.995）/ 多模态大模型 / 红外温差判据，检测框取证留痕
- 真 ReAct 多 Agent 编排、SSE 流式轨迹、会话记忆、标准 MCP 服务端（官方 SDK）
- 电力规程 RAG：BM25 检索 + 可选向量混合检索（193 知识块）
- 统一 Token 鉴权、角色权限、高风险写操作审批闸门、审计哈希链
- 能耗与双碳分析、主动预警、定时自主巡检
- Vue3 工作台 / 看板 / 台账 / 工单 / 系统诊断页

## 架构

    frontend (Vue 3, 5173) → backend (Spring Boot 2.7, 8080)
                           → ai-service (FastAPI, 8000) → defect-model (YOLOv8, 8501)
    MySQL 8.0（默认 3306；本机独立实例 3308）

## 快速开始（Docker）

    docker compose -f deploy/docker-compose.yml up -d --build

前端 http://localhost/ ；后端 http://localhost:8080/api/dashboard/health ；AI http://localhost:8000/v1/health

## 本机启动（Windows）

见 docs/10-本机启动指南.md。要点：MySQL 数据目录 `.local/mysql-data-3308`；
Python 依赖装齐后启动 `python -m uvicorn main:app --port 8000`；
后端 `mvn spring-boot:run`；前端 `npm run dev`。

演示账号：admin / inspector / repairer，统一口令 admin123。仅限本机演示环境。

## 配置

复制 `ai-service/.env.example` 为 `.env`。未配置大模型密钥时自动降级为规则编排模式，
多 Agent 流程仍可完整运行。生产环境必须替换 SERVICE_TOKEN、MCP_READ_TOKEN、
MCP_WRITE_TOKEN、PHOTO_SIGNING_SECRET，并设置 DEMO_AUTO_DEFECTS=false。

## 目录

backend/ 业务后端；ai-service/ Agent 与 RAG；defect-model/ 自研检测；
frontend/ 前端；gateway/ 动环网关；sql/ 建库；deploy/ 编排；docs/ 设计、测试与部署文档；
pilot/ 试点模板；submission/ 提交材料。

## 验证

`pytest ai-service/tests`、`mvn test`、`.ci/run_all.py`。

## 数据与许可

`defect-model/dataset/` 为程序化生成的半合成样本，生成方式见 defect-model/README.md。
`pilot/` 目前只有空白模板，不含已完成试点或用户验收结论。
第三方组件协议见 docs/05；本项目 LICENSE 限制商业使用与二次参赛。
