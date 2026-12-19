// 统一的中文枚举映射：避免各页面重复定义、也避免英文枚举直接暴露给用户

export const DEVICE_TYPE_LABEL: Record<string, string> = {
  TRANSFORMER: '变压器',
  SWITCHGEAR: '开关柜',
  METER: '仪表',
  CABINET: '屏柜'
}

export const DEVICE_STATUS_LABEL: Record<string, string> = {
  RUNNING: '运行中',
  MAINTENANCE: '检修中',
  OFFLINE: '停运'
}

export const DEFECT_TYPE_LABEL: Record<string, string> = {
  READING_ANOMALY: '读数异常',
  RUST: '锈蚀',
  OIL_LEAK: '漏油',
  SWITCH_MISPLACE: '开关错位',
  NORMAL: '正常'
}

export const DEFECT_LEVEL_LABEL: Record<string, string> = {
  GENERAL: '一般',
  SERIOUS: '严重',
  CRITICAL: '危急'
}

export const DEFECT_STATUS_LABEL: Record<string, string> = {
  OPEN: '待处理',
  HANDLING: '处理中',
  CLOSED: '已闭环'
}

export const ORDER_STATUS_LABEL: Record<string, string> = {
  CREATED: '待派发',
  ASSIGNED: '已派发',
  HANDLING: '处理中',
  ACCEPTING: '待验收',
  CLOSED: '已闭环'
}

export const PRIORITY_LABEL: Record<string, string> = {
  LOW: '低',
  MIDDLE: '中',
  HIGH: '高',
  URGENT: '紧急'
}

export const TASK_STATUS_LABEL: Record<string, string> = {
  PENDING: '待执行',
  RUNNING: '执行中',
  FINISHED: '已完成',
  OVERDUE: '已逾期'
}

/** 图表配色：低彩度编辑级色板（琥珀 / 墨绿 / 石灰 / 砖红 / 灰褐 / 青灰）。 */
export const CHART_COLORS = ['#b0621c', '#2e7d4f', '#5c636d', '#b03a2c', '#8a7a5c', '#4e6a6e']

/** 取中文标签，缺失时回退原值。 */
export function label(map: Record<string, string>, key?: string | number | null): string {
  if (key == null || key === '') return '-'
  return map[String(key)] || String(key)
}

/** 健康度 → Element Plus 标签类型。 */
export function healthTagType(score?: number | null): 'success' | 'primary' | 'warning' | 'danger' | 'info' {
  if (score == null) return 'info'
  if (score >= 90) return 'success'
  if (score >= 80) return 'primary'
  if (score >= 60) return 'warning'
  return 'danger'
}
