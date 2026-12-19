# 动环网关（Gateway）

电力配电房动环数据采集适配层，供后端能耗与遥测接口调用。

| 文件 | 职责 |
|---|---|
| `modbus_tcp.py` | Modbus TCP 采集通道 |
| `dlt645.py` | DL/T645 电表规约解析 |
| `poller.py` | 轮询调度与采集任务编排 |
| `points/` | 采集点表 |
| `tests/` | 协议解析与调度单测 |

## 配置

复制 `config.example.json` 为 `config.json` 后填写站点地址、端口、点表与采集周期。
`config.json` 含现场参数，不要提交到版本库。
