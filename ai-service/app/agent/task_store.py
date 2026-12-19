"""SQLite 持久化 Agent 任务与审批。

只保存任务、工具参数、轨迹和审批，不保存用户令牌/密钥。审批必须原子消费，
同一请求不能被两个并发审批请求重复执行。重启后待审批记录仍可查询和恢复。
"""
from __future__ import annotations

import hashlib
import json
import sqlite3
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Dict, List, Optional

from app.agent.actor import Actor
from app.config import get_settings

_SCHEMA = """
CREATE TABLE IF NOT EXISTS agent_run (
  run_id TEXT PRIMARY KEY,
  session_id TEXT NOT NULL,
  actor_user_id INTEGER,
  actor_username TEXT NOT NULL,
  actor_role TEXT NOT NULL,
  mode TEXT NOT NULL,
  status TEXT NOT NULL,
  error TEXT,
  conversation_json TEXT,
  created_at REAL NOT NULL,
  updated_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_agent_run_session ON agent_run(session_id, created_at);
CREATE TABLE IF NOT EXISTS agent_step (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  run_id TEXT NOT NULL,
  step_no INTEGER NOT NULL,
  agent TEXT NOT NULL,
  thought TEXT NOT NULL,
  action TEXT,
  action_input_json TEXT,
  observation_json TEXT,
  duration_ms INTEGER,
  created_at REAL NOT NULL,
  UNIQUE(run_id, step_no)
);
CREATE TABLE IF NOT EXISTS agent_approval (
  id TEXT PRIMARY KEY,
  run_id TEXT NOT NULL,
  tool TEXT NOT NULL,
  args_json TEXT NOT NULL,
  args_hash TEXT NOT NULL,
  summary TEXT NOT NULL,
  actor_username TEXT NOT NULL,
  status TEXT NOT NULL,
  created_at REAL NOT NULL,
  decided_at REAL,
  decided_by TEXT
);
CREATE INDEX IF NOT EXISTS idx_approval_run ON agent_approval(run_id, status);
"""


def canonical_json(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), default=str)


def args_hash(args: Dict[str, Any]) -> str:
    return hashlib.sha256(canonical_json(args).encode("utf-8")).hexdigest()


class AgentTaskStore:
    def __init__(self, path: Optional[str] = None) -> None:
        self.path = path or get_settings().agent_task_db
        Path(self.path).parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        with self._conn() as conn:
            conn.executescript(_SCHEMA)
            columns = {row[1] for row in conn.execute("PRAGMA table_info(agent_run)").fetchall()}
            if "conversation_json" not in columns:
                conn.execute("ALTER TABLE agent_run ADD COLUMN conversation_json TEXT")

    def _conn(self):
        conn = sqlite3.connect(self.path, timeout=10, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        return conn

    def create_run(self, session_id: str, actor: Actor, mode: str) -> str:
        run_id = str(uuid.uuid4())
        now = time.time()
        with self._lock, self._conn() as conn:
            conn.execute(
                "INSERT INTO agent_run(run_id,session_id,actor_user_id,actor_username,actor_role,mode,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
                (run_id, session_id, actor.user_id, actor.username, actor.role, mode, "RUNNING", now, now),
            )
        return run_id

    def update_status(self, run_id: str, status: str, error: Optional[str] = None) -> None:
        with self._lock, self._conn() as conn:
            conn.execute("UPDATE agent_run SET status=?,error=?,updated_at=? WHERE run_id=?",
                         (status, error, time.time(), run_id))

    def update_mode(self, run_id: str, mode: str) -> None:
        with self._lock, self._conn() as conn:
            conn.execute("UPDATE agent_run SET mode=?,updated_at=? WHERE run_id=?",
                         (mode, time.time(), run_id))

    def get_run(self, run_id: str) -> Optional[Dict[str, Any]]:
        with self._conn() as conn:
            row = conn.execute("SELECT * FROM agent_run WHERE run_id=?", (run_id,)).fetchone()
            return dict(row) if row else None

    def save_conversation(self, run_id: str, messages: List[Dict[str, Any]]) -> None:
        """只持久化模型对话与工具观察，不保存 Bearer 令牌；供审批后从断点续跑。"""
        with self._lock, self._conn() as conn:
            conn.execute("UPDATE agent_run SET conversation_json=?,updated_at=? WHERE run_id=?",
                         (canonical_json(messages), time.time(), run_id))

    def get_conversation(self, run_id: str) -> List[Dict[str, Any]]:
        run = self.get_run(run_id)
        if not run or not run.get("conversation_json"):
            return []
        try:
            data = json.loads(run["conversation_json"])
            return data if isinstance(data, list) else []
        except (TypeError, json.JSONDecodeError):
            return []

    def append_step(self, run_id: str, step_no: int, agent: str, thought: str,
                    action: Optional[str], action_input: Any, observation: Any,
                    duration_ms: Optional[int]) -> None:
        with self._lock, self._conn() as conn:
            conn.execute(
                "INSERT OR REPLACE INTO agent_step(run_id,step_no,agent,thought,action,action_input_json,observation_json,duration_ms,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                (run_id, step_no, agent, thought, action,
                 canonical_json(action_input) if action_input is not None else None,
                 canonical_json(observation) if observation is not None else None,
                 duration_ms, time.time()),
            )

    def list_steps(self, run_id: str) -> List[Dict[str, Any]]:
        with self._conn() as conn:
            rows = conn.execute("SELECT * FROM agent_step WHERE run_id=? ORDER BY step_no", (run_id,)).fetchall()
            return [dict(r) for r in rows]

    def create_approval(self, run_id: str, tool: str, args: Dict[str, Any],
                        summary: str, actor: Actor) -> Dict[str, Any]:
        approval_id = str(uuid.uuid4())
        now = time.time()
        with self._lock, self._conn() as conn:
            conn.execute(
                "INSERT INTO agent_approval(id,run_id,tool,args_json,args_hash,summary,actor_username,status,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                (approval_id, run_id, tool, canonical_json(args), args_hash(args), summary, actor.username, "PENDING", now),
            )
            conn.execute("UPDATE agent_run SET status=?,updated_at=? WHERE run_id=?", ("WAITING_APPROVAL", now, run_id))
        return self.get_approval(approval_id) or {}

    def get_approval(self, approval_id: str) -> Optional[Dict[str, Any]]:
        with self._conn() as conn:
            row = conn.execute("SELECT * FROM agent_approval WHERE id=?", (approval_id,)).fetchone()
            if not row:
                return None
            data = dict(row)
            data["args"] = json.loads(data["args_json"])
            return data

    def consume_approval(self, approval_id: str, actor: Actor, approved: bool) -> Dict[str, Any]:
        target = self.get_approval(approval_id)
        if not target:
            raise LookupError("审批不存在")
        if target["actor_username"] != actor.username:
            raise PermissionError("只能由发起任务的原用户审批")
        if target["status"] != "PENDING":
            raise RuntimeError("审批已消费，不能重复执行")
        status = "APPROVED" if approved else "REJECTED"
        with self._lock, self._conn() as conn:
            cur = conn.execute(
                "UPDATE agent_approval SET status=?,decided_at=?,decided_by=? WHERE id=? AND status='PENDING'",
                (status, time.time(), actor.username, approval_id),
            )
            if cur.rowcount != 1:
                raise RuntimeError("审批已被其他请求消费")
            run_status = "APPROVED" if approved else "CANCELLED"
            conn.execute("UPDATE agent_run SET status=?,updated_at=? WHERE run_id=?",
                         (run_status, time.time(), target["run_id"]))
        return self.get_approval(approval_id) or {}


_task_store: Optional[AgentTaskStore] = None


def get_task_store() -> AgentTaskStore:
    global _task_store
    if _task_store is None:
        _task_store = AgentTaskStore()
    return _task_store
