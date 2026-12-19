import request from './request'
import { getAuth } from '../utils/auth'

// ---------------- 类型 ----------------
export interface PageResult<T> {
  total: number
  pageNum: number
  pageSize: number
  records: T[]
}

export interface ChatPayload {
  sessionId?: string
  message: string
  deviceId?: number
  /** 本次指令关联的巡检/缺陷照片（/api/upload 返回的地址） */
  imageUrl?: string
  /** 最近若干轮对话，用于多轮上下文补全 */
  history?: Array<{ role: string; content: string }>
  /** 浏览器本地模型配置（BYOK），仅随请求发送，不进入服务端任务库 */
  llmConfig?: LLMConfigPayload
}

export interface LLMConfigPayload {
  baseUrl: string
  apiKey: string
  model: string
  visionModel?: string
  /** 仅用于浏览器表单记忆；后端仍按 OpenAI 兼容协议调用 */
  provider?: 'HUAWEI_PANGU' | 'CUSTOM'
}

export interface LLMTestResult {
  ok: boolean
  model: string
  endpointHost: string
  latencyMs?: number
  status?: number
  message: string
  sample?: string
}

export interface LLMServiceStatus {
  defaultConfigured: boolean
  defaultModel?: string
  defaultEndpointHost?: string
  browserConfigEnabled: boolean
}

export interface TraceItem {
  step: number
  agent: string
  thought: string
  action?: string
  observation?: unknown
}

export interface ChatResult {
  sessionId: string
  answer: string
  agentsInvolved?: string[]
  trace?: TraceItem[]
  defectNo?: string
  workOrderNo?: string
  mode?: string
  executionMode?: string
  authMode?: string
  runId?: string
  taskStatus?: string
  pendingApproval?: {
    id: string
    runId?: string
    tool?: string
    summary: string
    status?: string
    args?: Record<string, unknown>
    display?: {
      action?: string
      title?: string
      device?: string
      fields?: Array<{ label: string; value: string }>
      description?: string
      suggestion?: string
      imageUrl?: string
      consequence?: string
    }
  }
  /** 本次编排总耗时（毫秒），执行轨迹标题展示用 */
  runMs?: number
  imageUrl?: string
}

// ---------------- 鉴权 ----------------
export interface RegisterPayload {
  username: string
  password: string
  confirmPassword: string
  realName: string
  phone: string
  email?: string
  orgName: string
  department?: string
  employeeNo: string
  requestedRole: 'INSPECTOR' | 'REPAIRER'
  captchaId: string
  captchaAnswer: string
}

export const authApi = {
  login: (username: string, password: string, otpCode?: string, captchaId?: string, captchaAnswer?: string) =>
    request.post<{ token: string; userId: number; username: string; realName: string; role: string; mustChangePassword?: boolean }>('/auth/login', {
      username, password, otpCode, captchaId, captchaAnswer
    }),
  register: (payload: RegisterPayload) =>
    request.post<{ id: number; username: string; status: string; message: string }>('/auth/register', payload),
  me: () => request.get('/auth/me'),
  logout: () => request.post<void>('/auth/logout'),
  captcha: () => request.get<{ captchaId: string; question: string; expiresInSeconds: number }>('/auth/captcha'),
  mfaStatus: () => request.get<Record<string, any>>('/auth/mfa/status'),
  mfaSetup: (password: string) => request.post<Record<string, any>>('/auth/mfa/setup', { password }),
  mfaEnable: (otpCode: string) => request.post<void>('/auth/mfa/enable', { otpCode }),
  mfaDisable: (password: string, otpCode: string) => request.post<void>('/auth/mfa/disable', { password, otpCode }),
  changePassword: (oldPassword: string, newPassword: string) =>
    request.post<void>('/auth/change-password', { oldPassword, newPassword })
}

// ---------------- 用户 ----------------
export interface UserListItem {
  id: number
  username: string
  realName: string
  role: string
  orgName?: string
  department?: string
}

export interface UserProfile {
  id: number
  username: string
  realName: string
  role: string
  status: string
  orgName?: string
  department?: string
  employeeNo?: string
  phone?: string
  email?: string
  requestedRole?: string
  statusReason?: string
  lastLoginAt?: string
  lastLoginIp?: string
  createTime?: string
  approvedAt?: string
  mfaEnabled?: boolean
  passwordChangedAt?: string
}

export interface AdminUserItem extends UserProfile {
  approvedBy?: number
  approvedAt?: string
  mfaEnabled?: boolean
}

export interface UserPageResult extends PageResult<AdminUserItem> {
  pages?: number
}

export const userApi = {
  /** 按角色查在用用户（role=REPAIRER 为可派单的维修人员） */
  list: (role?: string) => request.get<UserListItem[]>('/user/list', { params: { role } }),
  getRepairers: () => request.get<UserListItem[]>('/user/list', { params: { role: 'REPAIRER' } }),
  /** 个人中心 */
  profile: () => request.get<UserProfile>('/user/profile'),
  updateProfile: (phone: string, email?: string) =>
    request.put<void>('/user/profile', { phone, email }),
  /** 管理员账号治理 */
  page: (params: { keyword?: string; status?: string; role?: string; pageNum?: number; pageSize?: number }) =>
    request.get<UserPageResult>('/user/page', { params }),
  detail: (id: number) => request.get<AdminUserItem>(`/user/${id}`),
  approve: (id: number, payload: { role: string; orgName: string; department?: string }) =>
    request.post<void>(`/user/${id}/approve`, payload),
  reject: (id: number, reason: string) => request.post<void>(`/user/${id}/reject`, { reason }),
  disable: (id: number, reason: string) => request.post<void>(`/user/${id}/disable`, { reason }),
  enable: (id: number) => request.post<void>(`/user/${id}/enable`),
  changeRole: (id: number, role: string) => request.post<void>(`/user/${id}/role`, { role }),
  resetPassword: (id: number) => request.post<{ temporaryPassword: string; message: string }>(`/user/${id}/reset-password`)
}

// ---------------- 人员资质与现场遥测 ----------------
export interface QualificationItem {
  id: number
  userId: number
  qualificationType: string
  certificateNo: string
  issuingAuthority: string
  validFrom?: string
  validUntil: string
  verificationStatus: 'PENDING' | 'VERIFIED' | 'DEMO'
  status: 'ACTIVE' | 'REVOKED'
  verifiedAt?: string
  remark?: string
}

export const qualificationApi = {
  my: () => request.get<QualificationItem[]>('/qualification/my'),
  page: () => request.get<QualificationItem[]>('/qualification/page'),
  expiring: (days = 60) => request.get<QualificationItem[]>('/qualification/expiring', { params: { days } }),
  create: (data: Partial<QualificationItem>) => request.post<QualificationItem>('/qualification', data),
  verify: (id: number) => request.post<void>(`/qualification/${id}/verify`),
  revoke: (id: number) => request.post<void>(`/qualification/${id}/revoke`)
}

export const telemetryApi = {
  status: () => request.get<Record<string, any>>('/telemetry/status'),
  importCsv: (file: File, sourceRef: string) => {
    const form = new FormData()
    form.append('file', file)
    form.append('sourceRef', sourceRef)
    return request.post<{ accepted: number; duplicates: number; rejected: number; errors: string[] }>('/telemetry/import', form)
  }
}

// ---------------- 文件上传 ----------------
/** 巡检/缺陷照片上传（≤10MB 图片），返回可直接访问的 URL。 */
export const uploadPhoto = (file: File) => {
  const form = new FormData()
  form.append('file', file)
  return request.post<{ url: string; name: string; size: number }>('/upload', form)
}

/**
 * Agent 对话流（SSE）：每步轨迹实时推送，final 携带完整结果。
 * 走 /ai 代理直连 AI 微服务；onTrace 收到逐步事件，onDelta 收到大模型答案的
 * token 增量（规则模式无 delta），返回最终结果。
 */
export async function streamChat(
  payload: ChatPayload,
  onTrace: (t: TraceItem) => void,
  signal?: AbortSignal,
  onDelta?: (text: string) => void
): Promise<ChatResult> {
  const auth = getAuth()
  const resp = await fetch('/ai/v1/agent/chat/stream', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(auth?.token ? { Authorization: `Bearer ${auth.token}` } : {})
    },
    body: JSON.stringify(payload),
    signal
  })
  if (!resp.ok || !resp.body) throw new Error(`流式接口不可用（${resp.status}）`)
  const reader = resp.body.getReader()
  const decoder = new TextDecoder()
  let buf = ''
  let final: ChatResult | null = null
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    buf += decoder.decode(value, { stream: true })
    const parts = buf.split('\n\n')
    buf = parts.pop() || ''
    for (const part of parts) {
      const line = part.trim()
      if (!line.startsWith('data: ')) continue
      const evt = JSON.parse(line.slice(6))
      if (evt.type === 'trace') onTrace(evt.data as TraceItem)
      else if (evt.type === 'delta') onDelta?.(evt.data?.text || '')
      else if (evt.type === 'final') final = evt.data as ChatResult
      else if (evt.type === 'error') throw new Error(evt.data?.message || '编排执行失败')
    }
  }
  if (!final) throw new Error('流式响应未返回结果')
  return final
}

function aiHeaders(): Record<string, string> {
  const auth = getAuth()
  return {
    'Content-Type': 'application/json',
    ...(auth?.token ? { Authorization: `Bearer ${auth.token}` } : {})
  }
}

async function aiJson<T>(path: string, init: RequestInit): Promise<T> {
  const resp = await fetch(`/ai/v1${path}`, init)
  if (!resp.ok) {
    let detail = ''
    try {
      const body = await resp.json()
      detail = typeof body?.detail === 'string' ? body.detail : JSON.stringify(body?.detail || body)
    } catch {
      detail = resp.statusText
    }
    if (resp.status === 404 && path.includes('/agent/llm/')) {
      detail = '模型接口未加载：当前 AI 服务仍是旧进程，请重启 AI 服务后强制刷新页面'
    }
    throw new Error(detail || `请求失败（${resp.status}）`)
  }
  return resp.json() as Promise<T>
}

/** 模型连接自检：真实发起一次最小对话，不保存配置。 */
export function testLLMConnection(config: LLMConfigPayload): Promise<LLMTestResult> {
  return aiJson('/agent/llm/test', {
    method: 'POST',
    headers: aiHeaders(),
    body: JSON.stringify({ config })
  })
}

/** 服务端默认模型状态，只返回模型名和主机，不返回密钥。 */
export function llmServiceStatus(): Promise<LLMServiceStatus> {
  return aiJson('/agent/llm/status', { method: 'GET', headers: aiHeaders() })
}

/** 流式通道不可用时的直连兜底；密钥不经过 Java 审计链路。 */
export function chatOnce(payload: ChatPayload): Promise<ChatResult> {
  return aiJson('/agent/chat', {
    method: 'POST',
    headers: aiHeaders(),
    body: JSON.stringify(payload)
  })
}

/** 审批通过并续跑；续跑仍使用当前浏览器模型配置。 */
export function approveAgentAction(approvalId: string, llmConfig?: LLMConfigPayload): Promise<Record<string, any>> {
  return aiJson(`/agent/approvals/${approvalId}/approve`, {
    method: 'POST',
    headers: aiHeaders(),
    body: JSON.stringify(llmConfig ? { llmConfig } : {})
  })
}

export function rejectAgentAction(approvalId: string): Promise<Record<string, any>> {
  return aiJson(`/agent/approvals/${approvalId}/reject`, {
    method: 'POST',
    headers: aiHeaders(),
    body: JSON.stringify({})
  })
}

// ---------------- 智能体 ----------------
export const agentApi = {
  chat: (payload: ChatPayload) => request.post<ChatResult>('/agent/chat', payload),
  detect: (imageUrl: string, detectType = 'DEFECT') =>
    request.post<Record<string, any>>('/agent/detect', { imageUrl, detectType }),
  approve: (approvalId: string) =>
    request.post<Record<string, any>>(`/agent/approvals/${approvalId}/approve`),
  reject: (approvalId: string) =>
    request.post<Record<string, any>>(`/agent/approvals/${approvalId}/reject`)
}

// ---------------- 看板 ----------------
export const dashboardApi = {
  health: () => request.get<string>('/dashboard/health'),
  overview: () => request.get<Record<string, any>>('/dashboard/overview'),
  defectTrend: (days = 7) => request.get<Array<{ date: string; count: number }>>('/dashboard/defect-trend', { params: { days } }),
  /** 试点运行统计：AI 与人工的作业量对照 */
  trial: () => request.get<Record<string, any>>('/dashboard/trial'),
  /** 设备状态评价：正常/注意/异常/严重四级分布与下次评价日期 */
  stateEvaluation: () => request.get<Record<string, any>>('/dashboard/state-evaluation'),
  /** 月度运行分析报告（month=yyyy-MM，默认当月） */
  monthlyReport: (month?: string) =>
    request.get<Record<string, any>>('/dashboard/monthly-report', { params: { month } })
}

// ---------------- 两票（工作票/操作票） ----------------
export interface TicketItem {
  id: number
  ticketNo: string
  ticketType: 'OPERATION' | 'WORK'
  deviceId?: number
  workOrderId?: number
  title: string
  content?: string
  steps?: string
  fiveCheck?: string
  /** 逐项执行留痕（JSON 数组：index/at/operator） */
  stepLogs?: string
  status: 'DRAFT' | 'ISSUED' | 'EXECUTING' | 'FINISHED' | 'CANCELLED'
  issuer?: string
  permitter?: string
  operatorName?: string
  guardian?: string
  plannedStart?: string
  plannedEnd?: string
  noticeText?: string
  remark?: string
  createTime?: string
}

export interface FiveCheckItem {
  name: string
  pass: boolean
  detail: string
}

export interface RehearsalStep {
  index: number
  step: string
  action: string
  state: { breaker: string; isolator: string; ground: string; voltageVerified: boolean; fenced: boolean }
  risk?: string | null
}

export interface RehearsalResult {
  assumption: string
  initialState: RehearsalStep['state']
  steps: RehearsalStep[]
  riskCount: number
  fiveCheck: FiveCheckItem[]
  passed: boolean
  boundary: string
}

export const ticketApi = {
  page: (params: Record<string, unknown>) => request.get<PageResult<TicketItem>>('/ticket/page', { params }),
  detail: (id: number) => request.get<TicketItem>(`/ticket/${id}`),
  create: (data: Record<string, unknown>) => request.post<TicketItem>('/ticket', data),
  /** 五防预校验：拟票页边写边校 */
  check: (steps: string[]) => request.post<FiveCheckItem[]>('/ticket/check', { steps }),
  /** AI 拟票：RAG 规程 + 步骤模板，返回步骤草稿与五防复核 */
  aiDraft: (data: Record<string, unknown>) =>
    request.post<{ steps: string[]; fiveCheck: FiveCheckItem[]; kbRefs: string[]; note: string; deviceName?: string }>('/ticket/ai-draft', data),
  /** 操作序列数字预演：逐步状态快照与风险定位 */
  rehearse: (steps: string[]) => request.post<RehearsalResult>('/ticket/rehearse', { steps }),
  issue: (id: number) => request.post<void>(`/ticket/issue/${id}`),
  permit: (id: number) => request.post<void>(`/ticket/permit/${id}`),
  finish: (id: number, remark?: string) => request.post<void>(`/ticket/finish/${id}`, null, { params: { remark } }),
  cancel: (id: number) => request.post<void>(`/ticket/cancel/${id}`),
  /** 调用历史票：同一设备既往票面（可复用步骤） */
  history: (deviceId?: number, ticketType?: string, limit = 5) =>
    request.get<TicketItem[]>('/ticket/history', { params: { deviceId, ticketType, limit } }),
  /** 工单关联的票面（两票与工单联动） */
  byWorkOrder: (workOrderId: number) => request.get<TicketItem[]>(`/ticket/by-work-order/${workOrderId}`),
  /** 现场逐项确认执行：服务端强制顺序，跳项会被拒绝 */
  confirmStep: (id: number, index: number) =>
    request.post<void>(`/ticket/confirm/${id}`, null, { params: { index } })
}

// ---------------- 设备台账 ----------------
export const deviceApi = {
  page: (params: Record<string, unknown>) => request.get<PageResult<any>>('/device/page', { params }),
  create: (data: Record<string, unknown>) => request.post<any>('/device', data),
  update: (data: Record<string, unknown>) => request.put<void>('/device', data),
  remove: (id: number) => request.delete<void>(`/device/${id}`),
  /** 设备履历真聚合：一次拉回该设备的缺陷 / 工单 / 巡检记录 */
  profile: (id: number) =>
    request.get<{ device: any; defects: any[]; workOrders: any[]; inspections: any[] }>(`/device/${id}/profile`),
  /** 批量导入真实设备台账（CSV 文本），返回新增/更新/失败统计 */
  importCsv: (csv: string) =>
    request.post<{ created: number; updated: number; failed: number; errors: string[] }>('/device/import', { csv })
}

// ---------------- 能耗与双碳 ----------------
export const energyApi = {
  overview: () => request.get<Record<string, any>>('/energy/overview'),
  loadCurve: () => request.get<{ date: string; nowHour: number; rooms: Array<{ room: string; kw: number[]; temp: number[] }> }>('/energy/load-curve'),
  deviceCurve: (id: number) => request.get<Record<string, any>>(`/energy/device/${id}/curve`),
  alerts: () => request.get<Array<Record<string, any>>>('/energy/alerts'),
  history: (params: { start: string; end: string; deviceId?: number }) =>
    request.get<Record<string, any>>('/energy/history', { params })
}

// ---------------- 审计与合规 ----------------
export interface AuditLogItem {
  id: number
  traceId: string
  userId?: number
  username?: string
  role?: string
  eventType: string
  action: string
  httpMethod: string
  requestPath: string
  queryString?: string
  statusCode: number
  success: boolean
  clientIp: string
  userAgent?: string
  requestBody?: string
  durationMs?: number
  createdAt: string
}

export interface ComplianceItem {
  id: number
  requirementNo: string
  title: string
  sourceType: 'PUBLIC_REGULATION' | 'PUBLIC_PROCUREMENT' | 'REAL_USER'
  sourceRef?: string
  sourceUrl?: string
  requirement: string
  systemResponse?: string
  status: string
  verificationStatus: string
  proposedBy?: string
  confirmedBy?: string
  confirmedAt?: string
  evidenceRef?: string
  owner?: string
  dueDate?: string
  createTime?: string
}

export const auditApi = {
  logs: (params: Record<string, unknown>) => request.get<PageResult<AuditLogItem>>('/audit/logs', { params }),
  summary: () => request.get<Record<string, any>>('/audit/summary'),
  verify: () => request.get<Record<string, any>>('/audit/verify')
}

export const complianceApi = {
  list: (sourceType?: string) => request.get<ComplianceItem[]>('/compliance/requirements', { params: { sourceType } }),
  summary: () => request.get<Record<string, any>>('/compliance/summary'),
  create: (data: Partial<ComplianceItem>) => request.post<ComplianceItem>('/compliance/requirements', data)
}

// ---------------- 告警通知与交接班 ----------------
export interface NotificationItem {
  id: number
  category: string
  severity: string
  title: string
  content?: string
  targetRole: string
  targetUser?: string
  bizType?: string
  bizId?: number
  readFlag: boolean
  createdAt: string
}

export interface ShiftHandoverItem {
  id: number
  handoverNo: string
  outgoingName: string
  incomingName: string
  summary: string
  pendingItems?: string
  safetyTools?: string
  status: 'PENDING_INCOMING' | 'SIGNED'
  signedAt?: string
  createTime: string
}

export const notificationApi = {
  my: (unreadOnly = false) => request.get<NotificationItem[]>('/notification/my', { params: { unreadOnly } }),
  unread: () => request.get<{ count: number }>('/notification/unread-count'),
  read: (id: number) => request.post<void>(`/notification/${id}/read`)
}

export const shiftApi = {
  today: () => request.get<Record<string, any>>('/shift-log/today'),
  handovers: () => request.get<ShiftHandoverItem[]>('/shift-log/handover/today'),
  createHandover: (data: { incomingName: string; summary: string; pendingItems?: string; safetyTools?: string }) =>
    request.post<ShiftHandoverItem>('/shift-log/handover', data),
  acceptHandover: (id: number) => request.post<ShiftHandoverItem>(`/shift-log/handover/${id}/accept`)
}

// ---------------- 动力环境（动环监控） ----------------
export const envApi = {
  status: () => request.get<{ updatedAt: string; rooms: Array<Record<string, any>>; dataSource?: string }>('/env/status'),
  curve: (room: string) => request.get<Record<string, any>>('/env/curve', { params: { room } }),
  linkage: () => request.get<{ rules: Array<Record<string, any>>; events: Array<Record<string, any>> }>('/env/linkage')
}

// ---------------- 规程知识库（RAG 资产） ----------------
export const kbApi = {
  stats: () => request.get<Record<string, any>>('/kb/stats'),
  search: (query: string) => request.post<Record<string, any>>('/kb/search', { query })
}

// ---------------- 试点反馈与试用申请（用户验证闭环） ----------------
export interface FeedbackItem {
  id?: number
  type: string
  org?: string
  role?: string
  contact?: string
  satisfaction?: number
  content: string
  createTime?: string
}

export const feedbackApi = {
  submit: (data: FeedbackItem) => request.post<FeedbackItem>('/feedback', data),
  page: (params: Record<string, unknown>) => request.get<PageResult<FeedbackItem>>('/feedback/page', { params }),
  stats: () => request.get<{ total: number; byType: Record<string, number>; typeLabels: Record<string, string>; avgSatisfaction: number; satisfactionSamples: number }>('/feedback/stats')
}

// ---------------- 巡检 ----------------
export interface InspectionCheckResult {
  item: string
  status: 'NORMAL' | 'ABNORMAL'
  value?: string
  unit?: string
}

export interface InspectionFinishPayload {
  photos: string[]
  remark?: string
  checkResults: InspectionCheckResult[]
  defectType?: string
  defectLevel?: string
  defectDescription?: string
  defectSuggestion?: string
}

export const inspectionApi = {
  page: (params: Record<string, unknown>) => request.get<PageResult<any>>('/inspection/page', { params }),
  autoDispatch: () => request.post<{ generated: number; message: string }>('/inspection/auto-dispatch'),
  start: (id: number) => request.post<void>(`/inspection/${id}/start`),
  finish: (id: number, payload: InspectionFinishPayload) =>
    request.post<{ defectNo?: string }>(`/inspection/${id}/finish`, payload)
}

// ---------------- 工单 ----------------
export const workOrderApi = {
  page: (params: Record<string, unknown>) => request.get<PageResult<any>>('/work-order/page', { params }),
  detail: (id: number) => request.get<any>(`/work-order/${id}`),
  createFromDefect: (payload: Record<string, unknown>) => request.post<any>('/work-order/from-defect', payload),
  assign: (id: number, assignee: string) =>
    request.post<void>(`/work-order/assign/${id}`, null, { params: { assignee } }),
  handle: (id: number) => request.post<void>(`/work-order/handle/${id}`),
  finish: (id: number, remark: string, causeAnalysis?: string, spareParts?: string) =>
    request.post<void>(`/work-order/finish/${id}`, null, { params: { remark, causeAnalysis, spareParts } }),
  accept: (id: number) => request.post<void>(`/work-order/accept/${id}`),
  acceptWithNote: (id: number, acceptanceNote: string) =>
    request.post<void>(`/work-order/accept/${id}`, null, { params: { acceptanceNote } })
}

// ---------------- 缺陷 ----------------
export const defectApi = {
  page: (params: Record<string, unknown>) => request.get<PageResult<any>>('/defect/page', { params }),
  report: (data: Record<string, unknown>) => request.post<any>('/defect/report', data),
  updateStatus: (id: number, status: string) =>
    request.put<void>(`/defect/${id}/status`, null, { params: { status } }),
  /** 相似历史缺陷与处置经验（辅助消缺决策） */
  similar: (id: number, limit = 5) =>
    request.get<Array<{
      id: number; defectNo: string; deviceName?: string; defectType: string; defectLevel: string
      description: string; suggestion?: string; status: string; createTime?: string
      score: number; closeHours?: number
    }>>(`/defect/${id}/similar`, { params: { limit } })
}

// ---------------- 系统能力自检 ----------------
export interface DiagnosticsItem {
  key: string
  name: string
  group: string
  /** ok=已启用并验证通过；enabled=已配置；off=未启用；fail=探测失败 */
  status: 'ok' | 'enabled' | 'off' | 'fail'
  detail: string
  hint?: string
}

export interface DiagnosticsResult {
  probe: boolean
  summary: Record<string, number>
  items: DiagnosticsItem[]
}

export const diagnosticsApi = {
  run: (probe = false) => request.get<DiagnosticsResult>('/agent/diagnostics', { params: { probe } })
}

// ---------------- 设备健康画像与预测性维护 ----------------
export interface HealthFactor {
  defectType: string
  defectLevel: string
  daysAgo: number
  impact: number
  note?: string | null
}

export interface HealthPortrait {
  deviceId: number
  deviceCode?: string
  deviceName: string
  deviceType?: string
  roomCode?: string
  status?: string
  healthScore: number
  /** STABLE / SLOW_DECLINE / DECLINING */
  trend: string
  declinePerMonth: number
  /** 预计跌破预警线所需天数；null 表示速率平缓无预警窗口 */
  projectedDaysToWarning: number | null
  /** CRITICAL / HIGH / MEDIUM / LOW */
  riskLevel: string
  defectCount: number
  defectsRecent30d: number
  factors: HealthFactor[]
  suggestions: string[]
  confidence: number
}

export interface HealthPortraitResult {
  generatedAt: string
  total: number
  avgHealthScore: number
  byRisk: Record<string, number>
  needActionCount: number
  portraits: HealthPortrait[]
}

export const predictiveApi = {
  /** 全站设备健康画像 + 劣化预测（后端聚合设备与历史缺陷，交由 AI 模型输出） */
  healthPortrait: () => request.get<HealthPortraitResult>('/dashboard/health-portrait')
}