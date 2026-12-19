<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, Promotion, Picture, CopyDocument, Microphone, Paperclip, Close } from '@element-plus/icons-vue'
import {
  agentApi, approveAgentAction, chatOnce, llmServiceStatus, rejectAgentAction, streamChat, uploadPhoto,
  type ChatPayload, type ChatResult, type LLMServiceStatus, type TraceItem
} from '../api'
import PageHeader from '../components/PageHeader.vue'
import LLMSettingsDrawer from '../components/LLMSettingsDrawer.vue'
import { DEFECT_TYPE_LABEL, label } from '../utils/options'
import { loadLLMConfig, type SavedLLMConfig } from '../utils/llmConfig'
import { removeKey } from '../utils/storage'

interface Message {
  role: 'user' | 'agent'
  text: string
  /** 打字机已展示的字符数；undefined 表示无需动画（历史恢复/错误消息/真流式已完整） */
  shown?: number
  /** 用户消息附带的照片（/api/upload 返回的地址） */
  imageUrl?: string
  /** 流式执行中：已实时到达的轨迹步骤（final 到达后合并进 trace） */
  live?: TraceItem[]
  streaming?: boolean
  agents?: string[]
  trace?: TraceItem[]
  /** 编排总耗时（毫秒），轨迹折叠面板标题展示 */
  runMs?: number
  defectNo?: string
  workOrderNo?: string
  mode?: string
  executionMode?: string
  taskStatus?: string
  pendingApproval?: ChatResult['pendingApproval']
  approvalBusy?: boolean
  error?: boolean
  sources?: string[]
}

/** 从执行轨迹中提取知识库检索命中的规程标题，作为回答来源。 */
function extractSources(trace?: TraceItem[]): string[] {
  const hit = (trace || []).find(t => t.action === 'kb_search' && Array.isArray(t.observation))
  return hit ? (hit!.observation as string[]) : []
}

/** 构造最近若干轮对话，供服务端做多轮上下文补全。 */
function buildHistory(): Array<{ role: string; content: string }> {
  return messages.value
    .slice(-6)
    .filter(m => m.text && !m.error)
    .map(m => ({ role: m.role === 'user' ? 'user' : 'assistant', content: m.text.slice(0, 500) }))
}

const STORAGE_KEY = 'pi-chat-history'

const router = useRouter()
const sessionId = ref('')
const input = ref('')
const imageUrl = ref('')
const loading = ref(false)
const detecting = ref(false)
const messages = ref<Message[]>([])
const messagesEl = ref<HTMLElement>()
const llmOpen = ref(false)
const activeLLM = ref<SavedLLMConfig | null>(loadLLMConfig())
const serverLLM = ref<LLMServiceStatus | null>(null)

const llmBadge = computed(() => {
  if (activeLLM.value) return activeLLM.value.model
  if (serverLLM.value?.defaultConfigured) return '服务默认模型'
  return '接入模型'
})
const llmConnected = computed(() =>
  !!activeLLM.value || !!serverLLM.value?.defaultConfigured)

async function refreshLLMService() {
  try {
    serverLLM.value = await llmServiceStatus()
  } catch {
    // 未登录或服务暂不可达时保留当前徽标，不阻塞工作台
  }
}

function onLLMChanged(config: SavedLLMConfig | null) {
  activeLLM.value = config
  if (!config) refreshLLMService()
}

const examples = [
  '项目整体运行情况怎么样？',
  '查询当前未闭环缺陷和工单',
  '查询今天的巡检任务和两票',
  '巡检全部设备',
  '巡检 1 号干式变压器',
  '识别照片 http://localhost:8080/api/demo/rust-01.jpg',
  '接地刀闸位置异常应该怎么处理？',
  '今天用了多少电？碳排放怎么样？',
  '生成本日交接班日志'
]

const AGENT_LABEL: Record<string, string> = {
  PlannerAgent: '任务调度',
  InspectionSchedulerAgent: '巡检调度',
  DefectDetectionAgent: '缺陷识别',
  DefectAgent: '缺陷识别',
  DeviceAgent: '台账查询',
  DiagnosisAgent: '智能诊断',
  RootCauseAgent: '根因分析',
  WorkOrderAgent: '工单处理',
  PredictiveMaintenanceAgent: '预测运维',
  EnergyAgent: '能耗分析'
}

/** 从执行轨迹聚合「Agent 协作链」：按出现顺序列出参与 Agent 及其步数。 */
function agentNodes(m: Message): Array<{ agent: string; label: string; steps: number }> {
  const trace = m.trace || m.live || []
  const order: string[] = []
  const count: Record<string, number> = {}
  for (const t of trace) {
    if (!order.includes(t.agent)) order.push(t.agent)
    count[t.agent] = (count[t.agent] || 0) + 1
  }
  const seq = order.length ? order : (m.agents || [])
  return seq.map(a => ({ agent: a, label: label(AGENT_LABEL, a), steps: count[a] || 0 }))
}

function save() {
  // 仅保留最近 50 条消息；剥离打字机进度字段，历史恢复时永远从全文开始
  const keep = messages.value.slice(-50).map(({ shown, ...rest }) => rest)
  localStorage.setItem(STORAGE_KEY, JSON.stringify({ sessionId: sessionId.value, messages: keep }))
}

function scrollToBottom(force = false) {
  nextTick(() => {
    const el = messagesEl.value
    if (!el) return
    // 用户主动上翻查看历史时不强制拉底（可被用户打断的自动滚动）
    const nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 120
    if (force || nearBottom) el.scrollTop = el.scrollHeight
  })
}

/** 示例指令点击：回填输入框并聚焦（模板作用域不能直接引用 document，抽成方法）。 */
function focusInput() {
  nextTick(() => document.querySelector('textarea')?.focus())
}

onBeforeUnmount(() => {
  streamAbort?.abort()
  if (listening.value) recognizer?.stop()
})

function pushAgent(data: ChatResult) {
  const raw: Message = { role: 'agent', text: data.answer, shown: 0 }
  messages.value.push(raw)
  // 动画必须驱动响应式代理：直接改原始对象不会触发重渲染
  finalizeAgent(messages.value[messages.value.length - 1], data)
}

/** 一键复制完整回答（复制全文而非已展示部分）。 */
async function copyText(m: Message) {
  try {
    await navigator.clipboard.writeText(m.text)
    ElMessage.success('已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择文本')
  }
}

/** 回答中的缺陷/工单编号可点击跳转到对应管理页（看板钻取式交互）。 */
function gotoList(path: string) {
  router.push(path)
}

/* ---------- 语音输入（Web Speech API，不支持时按钮自动隐藏） ---------- */
const SpeechCtor = (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition
const micSupported = !!SpeechCtor
const listening = ref(false)
let recognizer: any = null

function toggleMic() {
  if (listening.value) {
    recognizer?.stop()
    return
  }
  recognizer = new SpeechCtor()
  recognizer.lang = 'zh-CN'
  recognizer.interimResults = false
  recognizer.onresult = (ev: any) => {
    const said = ev.results[0][0].transcript
    input.value = input.value ? `${input.value} ${said}` : said
  }
  recognizer.onend = () => { listening.value = false }
  recognizer.onerror = () => { listening.value = false }
  listening.value = true
  recognizer.start()
}

/** 回车发送需跳过输入法组合态（中文选词的回车不应发送）。 */
function onEnter(e: KeyboardEvent) {
  if ((e as any).isComposing) return
  send()
}

/* ---------- 图片附件（上传后作为 imageUrl 随指令发送） ---------- */
const MAX_IMG_SIZE = 10 * 1024 * 1024
const attach = ref<{ url: string; name: string } | null>(null)
const uploading = ref(false)
const fileInput = ref<HTMLInputElement>()

/** 校验并上传图片：单图、≤10MB、仅图片类型。 */
async function pickAttach(file: File) {
  if (uploading.value) return
  if (!file.type.startsWith('image/')) {
    ElMessage.warning('仅支持图片文件')
    return
  }
  if (file.size > MAX_IMG_SIZE) {
    ElMessage.warning('图片大小不能超过 10MB')
    return
  }
  uploading.value = true
  try {
    const data = await uploadPhoto(file)
    attach.value = { url: data.url, name: data.name || file.name }
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  } finally {
    uploading.value = false
  }
}

function onFileChange(ev: Event) {
  const el = ev.target as HTMLInputElement
  const file = el.files?.[0]
  if (file) pickAttach(file)
  el.value = '' // 允许再次选择同一文件
}

/** Ctrl+V 粘贴截图（粘贴事件从 textarea 冒泡到输入区容器）。 */
function onPaste(ev: ClipboardEvent) {
  const item = Array.from(ev.clipboardData?.items || []).find(i => i.type.startsWith('image/'))
  const file = item?.getAsFile()
  if (file) {
    ev.preventDefault()
    pickAttach(file)
  }
}

function onDrop(ev: DragEvent) {
  ev.preventDefault()
  const file = Array.from(ev.dataTransfer?.files || []).find(f => f.type.startsWith('image/'))
  if (file) pickAttach(file)
}

let streamAbort: AbortController | null = null

async function send() {
  const text = input.value.trim()
  if (!text || loading.value) return
  if (uploading.value) {
    ElMessage.warning('图片正在上传，请稍候')
    return
  }
  const history = buildHistory()
  const attachment = attach.value
  messages.value.push({ role: 'user', text, imageUrl: attachment?.url })
  input.value = ''
  attach.value = null
  loading.value = true
  scrollToBottom(true)

  // 流式：占位结果块实时显示每步轨迹；失败自动回退一次性接口
  const holder: Message = { role: 'agent', text: '', shown: 0, live: [], streaming: true }
  messages.value.push(holder)
  const proxy = messages.value[messages.value.length - 1]
  const payload: ChatPayload = { sessionId: sessionId.value, message: text, history }
  if (attachment) payload.imageUrl = attachment.url
  if (activeLLM.value) {
    payload.llmConfig = {
      baseUrl: activeLLM.value.baseUrl,
        apiKey: activeLLM.value.apiKey,
        model: activeLLM.value.model,
        ...(activeLLM.value.provider ? { provider: activeLLM.value.provider } : {}),
      ...(activeLLM.value.visionModel ? { visionModel: activeLLM.value.visionModel } : {})
    }
  }
  streamAbort = new AbortController()
  let data: ChatResult | null = null
  // 大模型模式会出现 delta token 增量：收到即关掉打字机，改为真流式
  let streamed = false
  try {
    data = await streamChat(payload, (t) => {
      proxy.live = [...(proxy.live || []), t]
      scrollToBottom()
    }, streamAbort.signal, (piece) => {
      if (!streamed) {
        streamed = true
        proxy.shown = undefined
        proxy.text = ''
      }
      proxy.text += piece
      scrollToBottom()
    })
  } catch (e: any) {
    streamAbort = null
    // 用户主动停止：不回退重跑（否则编排会执行两遍并重复落库）
    if (e?.name === 'AbortError') {
      proxy.streaming = false
      proxy.live = undefined
      proxy.shown = undefined
      proxy.text = '已按您的要求停止本次执行。已完成的步骤不会回滚，可重新发起巡检。'
      loading.value = false
      save()
      scrollToBottom()
      return
    }
    // 流式不可用：回退到一次性接口（同样可被 stopStream 中断）
    try {
      data = await chatOnce(payload)
    } catch (e2: any) {
      proxy.streaming = false
      proxy.live = []
      proxy.text = `请求失败：${e2?.message || '服务暂不可用'}`
      proxy.error = true
      loading.value = false
      save()
      scrollToBottom()
      return
    }
  }
  streamAbort = null
  proxy.streaming = false
  proxy.live = undefined
  sessionId.value = data.sessionId || sessionId.value
  // delta 流式收到的增量直接定稿；规则模式一次性结果即时渲染
  finalizeAgent(proxy, data)
  loading.value = false
  scrollToBottom()
}

/**
 * 最终结果落位：元信息 + 渲染（即时渲染，贴合调度终端的确定性呈现）。
 */
function finalizeAgent(holder: Message, data: ChatResult) {
  holder.text = data.answer
  holder.shown = undefined
  holder.agents = data.agentsInvolved
  holder.trace = data.trace
  holder.defectNo = data.defectNo || undefined
  holder.workOrderNo = data.workOrderNo || undefined
  holder.mode = data.mode
  holder.executionMode = data.executionMode
  holder.taskStatus = data.taskStatus
  holder.pendingApproval = data.pendingApproval
  holder.runMs = data.runMs
  holder.sources = extractSources(data.trace)
  save()
}

async function decideApproval(m: Message, approved: boolean) {
  const approval = m.pendingApproval
  if (!approval?.id || m.approvalBusy) return
  m.approvalBusy = true
  try {
    const browserConfig = activeLLM.value ? {
      baseUrl: activeLLM.value.baseUrl,
        apiKey: activeLLM.value.apiKey,
        model: activeLLM.value.model,
        ...(activeLLM.value.provider ? { provider: activeLLM.value.provider } : {}),
      ...(activeLLM.value.visionModel ? { visionModel: activeLLM.value.visionModel } : {})
    } : undefined
    const actionLabel = m.pendingApproval?.display?.action || '业务操作'
    const data = approved
      ? await approveAgentAction(approval.id, browserConfig)
      : await rejectAgentAction(approval.id)
    m.pendingApproval = (data.pendingApproval as ChatResult['pendingApproval']) || undefined
    m.taskStatus = String(data.taskStatus || (approved ? 'COMPLETED' : 'CANCELLED'))
    const continued = typeof data.answer === 'string' && data.answer.trim()
    if (continued) m.text += `\n\n${data.answer}`
    if (!approved) {
      m.text += '\n\n已拒绝本次写入，缺陷/工单未发生变化。'
    } else {
      const result = (data.result || {}) as Record<string, any>
      if (result.error) {
        m.text += `\n\n审批已通过，但执行失败：${result.error}`
        m.error = true
      } else if (result.defectNo) {
        m.defectNo = String(result.defectNo)
        if (!continued) m.text += `\n\n审批通过，缺陷 ${result.defectNo} 已登记。需要派工时可继续下达“为刚才的缺陷开单”。`
      } else if (result.orderNo) {
        m.workOrderNo = String(result.orderNo)
        if (!continued) m.text += `\n\n审批通过，工单 ${result.orderNo} 已创建并进入流转。`
      } else if (result.deletedDeviceId) {
        if (!continued) m.text += `\n\n审批通过，设备已从台账删除。`
      } else if (result.ok || result.id) {
        if (!continued) m.text += `\n\n审批通过，${actionLabel}已完成。`
      } else if (!continued) {
        m.text += '\n\n审批通过，工具已按原参数执行。'
      }
    }
    save()
  } catch (e: any) {
    ElMessage.error(e?.message || '审批操作失败，请刷新后核对任务状态')
  } finally {
    m.approvalBusy = false
  }
}

/** 安全渲染少量行内格式：先转义 HTML，再仅开放强调与行内代码。 */
function richText(text: string): string {
  const escaped = (text || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
  return escaped
    .replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>')
    .replace(/`([^`\n]+)`/g, '<code>$1</code>')
}

/** 中止进行中的流式编排（已完成的后端步骤不受影响，仅不再接收）。 */
function stopStream() {
  streamAbort?.abort()
  streamAbort = null
}

async function detectImage() {
  if (!imageUrl.value) {
    ElMessage.warning('请输入图片地址')
    return
  }
  if (detecting.value) return
  detecting.value = true
  messages.value.push({ role: 'user', text: `识别图片：${imageUrl.value}` })
  scrollToBottom(true)
  try {
    const data = await agentApi.detect(imageUrl.value, 'DEFECT')
    const t = data.defectType || data.detectType
    messages.value.push({
      role: 'agent',
      shown: undefined,
      text: `识别结果：${label(DEFECT_TYPE_LABEL, t)}，置信度 ${data.confidence ?? '-'}${data.description ? `。${data.description}` : ''}`
    })
  } catch (e: any) {
    messages.value.push({ role: 'agent', text: `识别失败：${e?.message || '服务暂不可用'}`, error: true })
  } finally {
    detecting.value = false
    save()
    scrollToBottom()
  }
}

function clearSession() {
  stopStream()
  messages.value = []
  sessionId.value = ''
  removeKey(STORAGE_KEY)
  ElMessage.success('会话已清空')
}

onMounted(() => {
  const raw = localStorage.getItem(STORAGE_KEY)
  if (raw) {
    try {
      const saved = JSON.parse(raw)
      messages.value = saved.messages || []
      sessionId.value = saved.sessionId || ''
      scrollToBottom()
    } catch {
      removeKey(STORAGE_KEY)
    }
  }
  refreshLLMService()
  // 跨页指令交接：一次接线图点击设备 → 携带「巡检 X」自动发起
  const pending = localStorage.getItem('pi-pending-cmd')
  if (pending) {
    localStorage.removeItem('pi-pending-cmd')
    input.value = pending
    setTimeout(() => { if (!loading.value) send() }, 300)
  }
})
</script>

<template>
  <div class="page">
    <PageHeader title="智能巡检工作台" desc="全项目查询 · 巡检研判 · 诊断 · 受控增删">
      <button class="model-trigger" type="button" :title="llmConnected ? '模型已接入，点击查看配置' : '接入大模型以启用自主规划'"
              @click="llmOpen = true">
        <span class="model-trigger__dot" :class="{ 'is-on': llmConnected }"></span>
        <span class="model-trigger__name">{{ llmBadge }}</span>
        <span class="model-trigger__hint">{{ activeLLM ? '本机' : serverLLM?.defaultConfigured ? '服务端' : '配置' }}</span>
      </button>
      <el-button :icon="Refresh" :disabled="!messages.length" @click="clearSession">清空会话</el-button>
    </PageHeader>

    <section class="panel panel--flush console">
      <!-- 指令流 -->
      <div class="console__body" ref="messagesEl">
        <div v-if="!messages.length" class="console__intro">
          <div class="console__intro-title">作业调度台</div>
          <div class="console__intro-desc">统一查询设备、缺陷、巡检、工单、两票与能耗；涉及新增、修改、删除或状态流转时，由你核对后执行。</div>
          <div class="console__examples">
            <div class="console__examples-label">可直接查询与操作的项目范围</div>
            <button v-for="ex in examples" :key="ex" class="console__example"
                    @click="input = ex; focusInput()">
              {{ ex }}
            </button>
          </div>
        </div>

        <div v-for="(m, i) in messages" :key="i" :class="['entry', m.role]">
          <!-- 用户指令：紧凑单行 -->
          <div v-if="m.role === 'user'" class="cmd">
            <span class="cmd__text">{{ m.text }}</span>
            <el-image v-if="m.imageUrl" class="cmd__img" :src="m.imageUrl" fit="cover"
                      :preview-src-list="[m.imageUrl]" preview-teleported hide-on-click-modal />
          </div>

          <!-- 助手结果：结构化块 -->
          <div v-else class="result" :class="{ 'is-error': m.error }">
            <!-- SSE 实时执行轨迹（final 到达前逐条显示） -->
            <template v-if="m.streaming">
              <div class="result__meta">
                <span class="result__who">调度引擎</span>
                <span class="result__chain">执行中</span>
              </div>
              <div v-if="agentNodes(m).length > 1" class="acl">
                <template v-for="(n, idx) in agentNodes(m)" :key="n.agent + idx">
                  <span class="acl__node">{{ n.label }}<em v-if="n.steps > 1">×{{ n.steps }}</em></span>
                  <span v-if="idx < agentNodes(m).length - 1" class="acl__arrow">→</span>
                </template>
              </div>
              <div v-for="t in m.live" :key="t.step" class="log log--live">
                <span class="log__no tnum">{{ String(t.step).padStart(2, '0') }}</span>
                <span class="log__agent">{{ label(AGENT_LABEL, t.agent) }}</span>
                <span class="log__thought">{{ t.thought }}</span>
                <span v-if="t.action" class="log__action mono">{{ t.action }}</span>
              </div>
              <!-- 大模型模式：delta token 增量实时上屏 -->
              <div v-if="m.text" class="result__body">{{ m.text }}<span class="type-cursor"></span></div>
            </template>
            <template v-else>
            <div class="result__meta">
              <span class="result__who">调度引擎</span>
              <span v-if="m.executionMode" class="result__mode">
                {{ m.executionMode === 'REACT_TOOL_CALLING' ? '模型自主规划' : '确定性工作流' }}
              </span>
              <span v-if="m.agents?.length" class="result__chain">多环节协同</span>
              <el-button v-if="!m.error && m.text" class="result__copy" link :icon="CopyDocument"
                         title="复制全文" @click="copyText(m)" />
            </div>

            <!-- Agent 协作链：按参与顺序展示「多专家会诊」链路 -->
            <div v-if="agentNodes(m).length > 1" class="acl">
              <template v-for="(n, idx) in agentNodes(m)" :key="n.agent + idx">
                <span class="acl__node" :class="{ 'is-planner': n.agent === 'PlannerAgent' }">
                  {{ n.label }}<em v-if="n.steps > 1">×{{ n.steps }}</em>
                </span>
                <span v-if="idx < agentNodes(m).length - 1" class="acl__arrow">→</span>
              </template>
            </div>

            <div class="result__body" v-html="richText(m.text.slice(0, m.shown ?? m.text.length))"></div>

            <div v-if="m.pendingApproval" class="approval">
              <div class="approval__head">
                <span class="approval__label">写入确认</span>
                <span class="approval__status">待人工核准</span>
              </div>
              <div class="approval__action">
                {{ m.pendingApproval.display?.action || m.pendingApproval.tool }}
              </div>
              <div v-if="m.pendingApproval.display?.device || m.pendingApproval.display?.title" class="approval__subject">
                {{ m.pendingApproval.display?.device || m.pendingApproval.display?.title }}
              </div>
              <div v-if="m.pendingApproval.display?.fields?.length" class="approval__facts">
                <div v-for="f in m.pendingApproval.display.fields" :key="f.label" class="approval__fact">
                  <span class="approval__fact-label">{{ f.label }}</span>
                  <span class="approval__fact-value">{{ f.value }}</span>
                </div>
              </div>
              <div v-if="m.pendingApproval.display?.description || m.pendingApproval.display?.suggestion"
                   class="approval__copy">
                <div v-if="m.pendingApproval.display?.description">
                  <span class="approval__copy-label">拟写入内容</span>
                  {{ m.pendingApproval.display.description }}
                </div>
                <div v-if="m.pendingApproval.display?.suggestion">
                  <span class="approval__copy-label">处置依据</span>
                  {{ m.pendingApproval.display.suggestion }}
                </div>
              </div>
              <el-image v-if="m.pendingApproval.display?.imageUrl" class="approval__evidence"
                        :src="m.pendingApproval.display.imageUrl" fit="cover"
                        :preview-src-list="[m.pendingApproval.display.imageUrl]" preview-teleported
                        hide-on-click-modal />
              <div class="approval__hint">
                {{ m.pendingApproval.display?.consequence || '批准后将按冻结参数执行，拒绝不会产生任何写入。' }}
              </div>
              <div class="approval__actions">
                <el-button size="small" type="primary" :loading="m.approvalBusy"
                           @click="decideApproval(m, true)">核对无误，批准执行</el-button>
                <el-button size="small" :disabled="m.approvalBusy"
                           @click="decideApproval(m, false)">拒绝写入</el-button>
              </div>
            </div>

            <div v-if="m.defectNo || m.workOrderNo" class="result__refs">
              <span class="result__refs-label">关联单据</span>
              <button v-if="m.defectNo" class="link mono" @click="gotoList('/defect')">缺陷 {{ m.defectNo }}</button>
              <button v-if="m.workOrderNo" class="link mono" @click="gotoList('/work-order')">工单 {{ m.workOrderNo }}</button>
            </div>

            <div v-if="m.sources?.length" class="result__refs">
              <span class="result__refs-label">依据规程</span>
              <span v-for="s in m.sources" :key="s" class="result__source">{{ s }}</span>
            </div>

            <el-collapse v-if="m.trace?.length" class="result__trace">
              <el-collapse-item :title="`执行轨迹 · ${m.trace.length} 步${m.runMs != null ? ` · ${(m.runMs / 1000).toFixed(1)}s` : ''}`">
                <div v-for="t in m.trace" :key="t.step" class="log">
                  <span class="log__no tnum">{{ String(t.step).padStart(2, '0') }}</span>
                  <span class="log__agent">{{ label(AGENT_LABEL, t.agent) }}</span>
                  <span class="log__thought">{{ t.thought }}</span>
                  <span v-if="t.action" class="log__action mono">{{ t.action }}</span>
                  <span v-if="t.observation" class="log__obs mono">→ {{ JSON.stringify(t.observation).slice(0, 120) }}</span>
                </div>
              </el-collapse-item>
            </el-collapse>
            </template>
          </div>
        </div>

        <div v-if="loading && !messages.some(m => m.streaming)" class="entry agent">
          <div class="result result--pending">
            <span class="result--pending-text">任务执行中</span>
          </div>
        </div>
      </div>

      <!-- 指令输入（支持选文件 / Ctrl+V 粘贴 / 拖拽三种方式附加图片） -->
      <div class="console__input" @paste="onPaste" @dragover.prevent @drop.prevent="onDrop">
        <div v-if="attach" class="attach-chip">
          <el-image class="attach-chip__thumb" :src="attach.url" fit="cover" />
          <span class="attach-chip__name">{{ attach.name }}</span>
          <el-button class="attach-chip__remove" link :icon="Close" title="移除附件" @click="attach = null" />
        </div>
        <div class="console__input-row">
          <el-input v-model="input" type="textarea" resize="none" :autosize="{ minRows: 1, maxRows: 4 }"
                    placeholder="输入巡检指令，回车执行，Shift + Enter 换行"
                    @keydown.enter.exact.prevent="onEnter" />
          <el-popover placement="top-start" :width="380" trigger="click">
            <template #reference>
              <el-button :icon="Picture" title="图像识别" />
            </template>
            <div class="img-pop">
              <el-input v-model="imageUrl" size="small" placeholder="demo://defect/rust-1.jpg 或 https://…" clearable
                        @keydown.enter="detectImage" />
              <el-button size="small" type="primary" :loading="detecting" @click="detectImage">识别</el-button>
            </div>
            <div class="img-pop-tip">地址含 rust / oil / switch / meter 关键词可演示对应缺陷识别</div>
          </el-popover>
          <el-button :icon="Paperclip" :loading="uploading" title="附加图片（可点击选择、Ctrl+V 粘贴或拖入）"
                     @click="fileInput?.click()" />
          <input ref="fileInput" type="file" accept="image/*" hidden @change="onFileChange" />
          <el-button v-if="micSupported" :icon="Microphone" :type="listening ? 'danger' : 'default'"
                     :title="listening ? '停止聆听' : '语音输入'" @click="toggleMic" />
          <el-button v-if="loading" type="danger" plain @click="stopStream">停止</el-button>
          <el-button v-else type="primary" :icon="Promotion" @click="send">执行</el-button>
        </div>
      </div>
    </section>

    <LLMSettingsDrawer v-model="llmOpen" @changed="onLLMChanged" />
  </div>
</template>

<style scoped>
.console { display: flex; flex-direction: column; height: calc(100vh - 166px); }

/* ---------- 模型状态入口：克制、可扫读 ---------- */
.model-trigger {
  display: inline-flex; align-items: center; gap: 7px;
  height: 30px; max-width: 230px; padding: 0 9px;
  border: 1px solid var(--border); border-radius: 3px;
  background: transparent; color: var(--text-muted);
  font-size: 11px; cursor: pointer;
  transition: border-color .12s ease, color .12s ease, background .12s ease;
}
.model-trigger:hover { border-color: var(--border-strong); color: var(--text); background: var(--bg-muted); }
.model-trigger__dot { width: 6px; height: 6px; flex: 0 0 auto; border-radius: 50%; background: var(--gray-300); }
.model-trigger__dot.is-on { background: var(--success, #2f855a); box-shadow: 0 0 0 2px color-mix(in srgb, var(--success, #2f855a) 14%, transparent); }
.model-trigger__name { max-width: 150px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--text); }
.model-trigger__hint { color: var(--text-subtle); font-size: 10px; letter-spacing: .03em; }

.console__body { flex: 1; overflow-y: auto; padding: 20px 22px; display: flex; flex-direction: column; gap: 14px; }

/* ---------- 欢迎区：无图标 hero，清单式 ---------- */
.console__intro { padding: 28px 0 12px; }
.console__intro-title { font-size: 16px; font-weight: 600; color: var(--text-strong); letter-spacing: .02em; }
.console__intro-desc { font-size: var(--fs-sm); color: var(--text-muted); margin-top: 6px; max-width: 540px; line-height: 1.7; }
.console__examples { margin-top: 20px; display: flex; flex-direction: column; gap: 2px; max-width: 560px; }
.console__examples-label { font-size: var(--fs-xs); color: var(--text-subtle); letter-spacing: .06em; margin-bottom: 6px; }
.console__example {
  display: flex; align-items: center; gap: 10px;
  padding: 7px 10px; border: none; background: transparent;
  border-left: 2px solid transparent;
  font-size: var(--fs-sm); color: var(--text);
  text-align: left; cursor: pointer;
  transition: background .12s ease, border-color .12s ease;
  border-radius: 0 3px 3px 0;
}
.console__example:hover { background: var(--bg-muted); border-left-color: var(--accent); }
.console__example .mono { color: var(--text-subtle); }

/* ---------- 用户指令行 ---------- */
.cmd { padding: 2px 0; }
.cmd__text { font-size: var(--fs-base); font-weight: 500; color: var(--text-strong); line-height: 1.7; }
.cmd__img {
  display: block; width: 132px; height: 92px; margin-top: 8px;
  border-radius: 4px; border: 1px solid var(--border); cursor: zoom-in;
}

/* ---------- 输入区图片附件 ---------- */
.attach-chip {
  display: inline-flex; align-items: center; gap: 8px;
  margin-bottom: 8px; padding: 5px 8px;
  background: var(--bg-surface); border: 1px solid var(--border); border-radius: 4px;
}
.attach-chip__thumb { width: 30px; height: 30px; border-radius: 3px; flex: 0 0 auto; }
.attach-chip__name {
  font-size: 12px; color: var(--text-muted);
  max-width: 220px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.attach-chip__remove { padding: 2px; }

/* ---------- 助手结果块 ---------- */
.result { padding: 2px 0; }
.result.is-error .result__who { color: var(--danger); }
.result__meta { display: flex; align-items: center; gap: 10px; margin-bottom: 6px; }
.result__who { font-size: var(--fs-xs); font-weight: 600; color: var(--text-strong); letter-spacing: .02em; }
.result__chain { font-size: var(--fs-xs); color: var(--text-muted); }

/* ---------- Agent 协作链（多智能体协同可视化） ---------- */
.acl { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin: 4px 0 8px; }
.acl__node {
  display: inline-flex; align-items: center; gap: 4px;
  font-size: 11px; color: var(--text);
  padding: 2px 9px; border-radius: 11px;
  border: 1px solid var(--border-strong); background: var(--bg-surface);
}
.acl__node.is-planner { border-color: var(--accent-line); color: var(--accent-strong); background: var(--accent-soft); }
.acl__node em { font-style: normal; color: var(--text-subtle); font-size: 10px; }
.acl__arrow { color: var(--text-subtle); font-size: 11px; }
.result__mode {
  font-size: 11px; color: var(--text-subtle);
  border: 1px solid var(--border); border-radius: 2px;
  padding: 0 5px; line-height: 1.6;
}
.result__copy { opacity: 0; transition: opacity .15s ease; padding: 2px; height: auto; margin-left: auto; }
.result:hover .result__copy { opacity: .7; }
.result__copy:hover { opacity: 1 !important; }
.result__body { font-size: var(--fs-base); line-height: 1.8; color: var(--text); white-space: pre-wrap; }
.result__body :deep(strong) { font-weight: 600; color: var(--text-strong); }
.result__body :deep(code) {
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, Consolas, monospace);
  font-size: .92em; padding: 1px 4px; border-radius: 2px;
  background: var(--bg-muted); color: var(--text-strong);
}

.approval {
  max-width: 680px; margin-top: 14px; padding: 13px 15px;
  border: 1px solid var(--border-strong); border-left: 3px solid var(--warning, #b7791f);
  border-radius: 3px; background: var(--bg-surface);
}
.approval__head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.approval__label { font-size: var(--fs-sm); font-weight: 600; color: var(--text-strong); }
.approval__status { font-size: var(--fs-xs); color: var(--warning, #b7791f); }
.approval__action { margin-top: 9px; font-size: 13px; font-weight: 600; color: var(--text-strong); }
.approval__subject { margin-top: 3px; font-size: var(--fs-xs); color: var(--text-muted); }
.approval__facts { display: flex; flex-wrap: wrap; gap: 7px 22px; margin-top: 10px; }
.approval__fact { display: flex; align-items: baseline; gap: 7px; font-size: var(--fs-xs); }
.approval__fact-label { color: var(--text-subtle); }
.approval__fact-value { color: var(--text); font-weight: 500; }
.approval__copy { margin-top: 9px; padding-top: 9px; border-top: 1px dashed var(--border); display: flex; flex-direction: column; gap: 5px; font-size: var(--fs-xs); line-height: 1.72; color: var(--text); }
.approval__copy-label { display: inline-block; min-width: 64px; margin-right: 7px; color: var(--text-subtle); }
.approval__evidence { display: block; width: 88px; height: 64px; margin-top: 9px; border: 1px solid var(--border); border-radius: 3px; cursor: zoom-in; }
.approval__hint { margin-top: 10px; font-size: var(--fs-xs); line-height: 1.7; color: var(--text-muted); }
.approval__actions { margin-top: 11px; display: flex; gap: 8px; }

.result__refs { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-top: 8px; font-size: var(--fs-xs); }
.result__refs-label { color: var(--text-muted); letter-spacing: .04em; }
.result__source { color: var(--text-muted); }
.result__source + .result__source::before { content: '·'; margin-right: 10px; color: var(--gray-300); }
.link {
  border: none; background: transparent; padding: 0;
  color: var(--accent-strong); cursor: pointer; font-size: var(--fs-xs);
}
.link:hover { text-decoration: underline; }

/* ---------- 执行轨迹：日志风格 ---------- */
.result__trace { margin-top: 10px; border-top: 1px dashed var(--border); }
.result__trace :deep(.el-collapse-item__header) {
  height: 30px; line-height: 30px;
  font-size: var(--fs-xs); color: var(--text-subtle);
  border: none; background: transparent;
}
.result__trace :deep(.el-collapse-item__wrap) { border: none; background: transparent; }
.result__trace :deep(.el-collapse-item__content) { padding-bottom: 6px; }

.log {
  display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap;
  padding: 4px 0;
  font-size: 12px;
  border-bottom: 1px solid var(--border-soft);
}
.log:last-child { border-bottom: none; }
.log--live .log__thought { color: var(--text); }
.log__no { color: var(--text-muted); flex: 0 0 auto; }
.log__agent { color: var(--primary-700); font-weight: 500; flex: 0 0 auto; }
.log__thought { color: var(--text-muted); flex: 1 1 200px; }
.log__action { color: var(--text); flex: 0 0 auto; }
.log__obs { color: var(--text-subtle); flex: 1 1 100%; padding-left: 28px; word-break: break-all; }

/* ---------- 待处理动画 ---------- */
.result--pending { display: flex; align-items: center; color: var(--text-subtle); font-size: var(--fs-sm); }
.result--pending-text { margin-left: 6px; }
.type-cursor {
  display: inline-block; width: 2px; height: 13px; margin-left: 2px;
  vertical-align: -2px; background: var(--primary-600);
  animation: cursor-blink .8s steps(1) infinite;
}
@keyframes cursor-blink { 50% { opacity: 0; } }

/* ---------- 输入区 ---------- */
.console__input { border-top: 1px solid var(--border); padding: 12px 14px; background: var(--bg-subtle); }
.console__input-row { display: flex; gap: 8px; align-items: flex-end; }
.img-pop { display: flex; gap: 8px; }
.img-pop-tip { margin-top: 8px; font-size: 12px; color: var(--text-subtle); line-height: 1.5; }
</style>
