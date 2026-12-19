"""业务枚举的中文映射。

与前端 `utils/options.ts` 保持一致：Agent 的回答、工单标题、缺陷描述
面向用户展示，不应直接暴露英文枚举。
"""

DEFECT_TYPE_CN = {
    "READING_ANOMALY": "读数异常",
    "RUST": "锈蚀",
    "OIL_LEAK": "漏油",
    "SWITCH_MISPLACE": "开关错位",
    "NORMAL": "正常",
}

DEFECT_LEVEL_CN = {
    "GENERAL": "一般",
    "SERIOUS": "严重",
    "CRITICAL": "危急",
}

DEVICE_STATUS_CN = {
    "RUNNING": "运行中",
    "MAINTENANCE": "检修中",
    "OFFLINE": "停运",
}

ORDER_STATUS_CN = {
    "CREATED": "待派发",
    "ASSIGNED": "已派发",
    "HANDLING": "处理中",
    "ACCEPTING": "待验收",
    "CLOSED": "已闭环",
}

PRIORITY_CN = {
    "LOW": "低",
    "MIDDLE": "中",
    "HIGH": "高",
    "URGENT": "紧急",
}


def defect_cn(code: str) -> str:
    return DEFECT_TYPE_CN.get(code, code)


def level_cn(code: str) -> str:
    return DEFECT_LEVEL_CN.get(code, code)


def device_status_cn(code: str) -> str:
    return DEVICE_STATUS_CN.get(code, str(code))


def order_status_cn(code: str) -> str:
    return ORDER_STATUS_CN.get(code, str(code))


def priority_cn(code: str) -> str:
    return PRIORITY_CN.get(code, str(code))
