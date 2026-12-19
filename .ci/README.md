# 回归测试脚本

四套端到端回归脚本，覆盖全部 REST 接口、AI 服务、边界输入与并发性能。
前提：本机 8080（Java 后端）与 8000（AI 服务）已启动。

```bash
python .ci/run_all.py     # 一键顺序执行下列全部脚本并汇总（推荐）
python .ci/api_test.py    # 第1遍：REST 全接口（含状态机/404/409 语义断言）
python .ci/ai_test.py     # 第2遍：AI 服务全接口 + 意图矩阵 + 降级模式
python .ci/edge_test.py   # 第3遍：边界与异常输入（类型错乱/注入/超长/脏结构）
python .ci/perf_test.py   # 第4遍：并发（chat 隔离/编号唯一性）与延迟基线
python .ci/feature_test.py # 第5遍：新功能专项（登录/SSE流式/MCP/大屏数据链路）
```

- 全部通过时各脚本输出「共 0 个问题」。
- **鉴权**：后端业务接口已统一 Token 鉴权，脚本会以演示账号
  `admin/admin123` 自动登录并携带令牌；新增鉴权负向断言
  （未登录 401、非管理员删除设备/验收工单 403）与新接口断言
  （用户列表 /user/list、设备履历 /device/{id}/profile）。
- `perf_test.py` 会产生演示数据（并发缺陷/工单），跑完建议重导 `sql/schema.sql` 恢复纯净演示库。
- `ci.yml` 为 CodeArts 流水线配置模板（单测 + 构建），端到端脚本需带真实环境运行。
