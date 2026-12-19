"""AI 微服务入口：Agent、RAG、视觉与受认证保护的 MCP 服务。"""
import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.api.routes import router
from app.config import get_settings
from app.mcp_auth import McpScopeMiddleware
from app.mcp_server import mount_mcp, session_manager
from app.rag.retriever import knowledge_base

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")


@asynccontextmanager
async def lifespan(_: FastAPI):
    manager = session_manager()
    if manager is not None:
        async with manager.run():
            yield
    else:
        yield


app = FastAPI(
    title="智巡电务 · AI Agent 微服务",
    description="校园配电房智能运维：多 Agent 协作 + 电力 RAG + 视觉工具",
    version="1.0.0",
    lifespan=lifespan,
)
settings = get_settings()
app.add_middleware(
    CORSMiddleware,
    allow_origins=[x.strip() for x in settings.cors_origins.split(",") if x.strip()],
    allow_credentials=False,
    allow_methods=["GET", "POST", "PUT", "DELETE", "OPTIONS"],
    allow_headers=["Authorization", "Content-Type", "X-Service-Token"],
)


app.add_middleware(McpScopeMiddleware)


app.include_router(router)
mount_mcp(app)


@app.get("/")
def root() -> dict:
    current = get_settings()
    return {
        "service": "power-insight-ai",
        "llmMode": "llm" if current.llm_enabled else "rule",
        "knowledgeChunks": len(knowledge_base.docs),
        "docs": "/docs",
    }


if __name__ == "__main__":
    import os
    import uvicorn
    uvicorn.run("main:app", host="0.0.0.0", port=int(os.getenv("AI_SERVICE_PORT", "8000")), reload=True)
