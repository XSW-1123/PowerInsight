"""一键回归：顺序执行本目录下全部端到端脚本并汇总结果。

用法（在项目根目录）：
    python .ci/run_all.py            # 全部脚本
    python .ci/run_all.py api ai     # 只跑指定前缀的脚本

前提：本机 8080（Java 后端）与 8000（AI 服务）已启动；数据库已导入 sql/schema.sql。
每个子脚本会打印「共 N 个问题」，本脚本汇总为总表并给出退出码（非 0 表示存在问题）。
"""
import subprocess
import sys
import time
from pathlib import Path

SCRIPTS = [
    ("api_test.py", "REST 全接口（含鉴权/状态机语义）"),
    ("ai_test.py", "AI 服务全接口 + 意图矩阵 + 降级模式"),
    ("edge_test.py", "边界与异常输入"),
    ("perf_test.py", "并发隔离与延迟基线（会产生演示数据）"),
    ("feature_test.py", "新功能专项（登录/SSE/MCP/大屏数据链路）"),
]


def has_python() -> str:
    return sys.executable or "python"


def run_one(script: str, here: Path) -> tuple[bool, str, float]:
    t0 = time.perf_counter()
    proc = subprocess.run([has_python(), str(here / script)],
                          cwd=str(here.parent), capture_output=True, text=True,
                          encoding="utf-8", errors="replace")
    cost = time.perf_counter() - t0
    out = (proc.stdout or "") + (proc.stderr or "")
    ok = proc.returncode == 0 and "共 0 个问题" in out
    return ok, out, cost


def main() -> int:
    here = Path(__file__).resolve().parent
    filters = sys.argv[1:]
    selected = [(s, d) for s, d in SCRIPTS if not filters or any(s.startswith(f) for f in filters)]
    if not selected:
        print("没有匹配的脚本")
        return 1

    print("=" * 66)
    print(" 「智巡电务」端到端回归 · 一键执行")
    print("=" * 66)
    results = []
    for script, desc in selected:
        print(f"\n>>> {script} —— {desc}")
        ok, out, cost = run_one(script, here)
        tail = [ln for ln in out.splitlines() if ln.strip()][-3:]
        for ln in tail:
            print("    " + ln)
        results.append((script, ok, cost))
        print(f"    -> {'通过' if ok else '存在问题'}（{cost:.1f}s）")

    print("\n" + "=" * 66)
    print(" 汇总")
    print("=" * 66)
    failed = 0
    for script, ok, cost in results:
        flag = "PASS" if ok else "FAIL"
        print(f"  [{flag}] {script:<20} {cost:6.1f}s")
        if not ok:
            failed += 1
    print(f"\n  共 {len(results)} 套脚本，失败 {failed} 套。")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())