<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deviceApi, ticketApi, type FiveCheckItem, type RehearsalResult, type TicketItem } from '../api'
import PageHeader from '../components/PageHeader.vue'
import QualificationPanel from '../components/QualificationPanel.vue'
import { getAuth, hasRole } from '../utils/auth'
import { loadJSON, saveJSON } from '../utils/storage'
import { escapeHtml, printHtml } from '../utils/print'

const TYPE_LABEL: Record<string, string> = { OPERATION: '操作票', WORK: '工作票' }
const STATUS_LABEL: Record<string, string> = {
  DRAFT: '草稿', ISSUED: '已签发', EXECUTING: '执行中', FINISHED: '已终结', CANCELLED: '已作废'
}

const list = ref<TicketItem[]>([])
const total = ref(0)
const loading = ref(false)
const detail = ref<TicketItem | null>(null)
const route = useRoute()
/** 从工单跳转过来时携带的工单 ID（工作票/安全措施操作票联动）。 */
const workOrderId = ref<number | undefined>(
  route.query.workOrderId ? Number(route.query.workOrderId) : undefined
)
const deviceMap = ref<Record<number, string>>({})

const QUERY_KEY = 'pi-ticket-query'
const query = reactive(Object.assign(
  { ticketType: '', status: '', pageNum: 1, pageSize: 10 },
  loadJSON(QUERY_KEY, {})
))

function dotTone(s: string) {
  return s === 'FINISHED' ? 'is-success' : s === 'EXECUTING' ? 'is-primary'
    : s === 'ISSUED' ? 'is-warning' : s === 'CANCELLED' ? 'is-danger' : ''
}

function parseSteps(json?: string): string[] {
  try { return json ? JSON.parse(json) : [] } catch { return [] }
}

function parseChecks(json?: string): FiveCheckItem[] {
  try { return json ? JSON.parse(json) : [] } catch { return [] }
}

interface StepLog { index: number; at: string; operator?: string }
function parseLogs(json?: string): StepLog[] {
  try { return json ? JSON.parse(json) : [] } catch { return [] }
}

function deviceName(id?: number) {
  return id != null ? deviceMap.value[id] || `设备#${id}` : '—'
}

/** 已确认步数（日志由服务端强制连续，取最大序号 + 1）。 */
function confirmedCount(row?: TicketItem | null) {
  return parseLogs(row?.stepLogs).reduce((max, l) => Math.max(max, l.index + 1), 0)
}

function canExecute(row: TicketItem) {
  return !!getAuth()?.realName && getAuth()?.realName === row.operatorName
}

function stepLogAt(row: TicketItem | null | undefined, index: number) {
  return parseLogs(row?.stepLogs).find(l => l.index === index)
}

function checkSummary(row: TicketItem) {
  const items = parseChecks(row.fiveCheck)
  if (!items.length) return '—'
  const passed = items.filter(i => i.pass).length
  return `${passed}/${items.length}`
}

function checkAllPass(row: TicketItem) {
  const items = parseChecks(row.fiveCheck)
  return items.length > 0 && items.every(i => i.pass)
}

async function load() {
  loading.value = true
  try {
    const data = await ticketApi.page({
      ticketType: query.ticketType, status: query.status,
      pageNum: query.pageNum, pageSize: query.pageSize
    })
    list.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function search() {
  query.pageNum = 1
  saveJSON(QUERY_KEY, { ticketType: query.ticketType, status: query.status, pageSize: query.pageSize })
  load()
}

async function openDetail(row: TicketItem) {
  detail.value = row
  try {
    detail.value = await ticketApi.detail(row.id)
  } catch { /* 列表行数据兜底 */ }
}

/** 统一包住流程操作：用户取消弹窗不产生未处理异常。 */
async function run(action: () => Promise<void>, successMsg: string) {
  try {
    await action()
    ElMessage.success(successMsg)
    load()
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close' && e?.message) ElMessage.error(e.message)
  }
}

function issue(row: TicketItem) {
  run(async () => {
    await ElMessageBox.confirm(
      `将以当前登录人「${getAuth()?.realName}」签发。系统会基于当前步骤重新执行五防复核，是否继续？`,
      '签发票面', { type: 'warning', confirmButtonText: '确认签发' }
    )
    await ticketApi.issue(row.id)
  }, '票面已签发')
}

function permit(row: TicketItem) {
  run(async () => {
    await ElMessageBox.confirm(
      `请确认现场安全措施已逐项布置到位，将以当前登录人「${getAuth()?.realName}」许可开工。`,
      '许可开工', { type: 'warning', confirmButtonText: '确认许可' }
    )
    await ticketApi.permit(row.id)
  }, '已许可开工')
}

function finish(row: TicketItem) {
  run(async () => {
    const { value } = await ElMessageBox.prompt('请输入工作终结说明', '票面终结', {
      inputValue: '作业完成，现场清理完毕，接地措施已拆除',
      inputValidator: (v: string) => (v && v.trim() ? true : '终结说明不能为空')
    })
    await ticketApi.finish(row.id, value)
  }, '票面已终结')
}

function cancel(row: TicketItem) {
  run(async () => {
    await ElMessageBox.confirm(`确定作废 ${row.ticketNo} 吗？作废后不可恢复。`, '作废票面', { type: 'warning' })
    await ticketApi.cancel(row.id)
  }, '票面已作废')
}

// ---------------- 操作序列数字预演（创新核心：状态推演而非关键词匹配） ----------------
const rehearsalVisible = ref(false)
const rehearsing = ref(false)
const rehearsal = ref<RehearsalResult | null>(null)

async function rehearse(steps: string[]) {
  if (!steps.length) {
    ElMessage.warning('请先填写或生成操作步骤')
    return
  }
  rehearsing.value = true
  try {
    rehearsal.value = await ticketApi.rehearse(steps)
    rehearsalVisible.value = true
  } catch (e: any) {
    ElMessage.error(e?.message || '预演失败')
  } finally {
    rehearsing.value = false
  }
}

// ---------------- AI 拟票对话框 ----------------
const dialogVisible = ref(false)
const devices = ref<any[]>([])
const drafting = ref(false)
const saving = ref(false)
const form = reactive({
  ticketType: 'OPERATION' as 'OPERATION' | 'WORK',
  deviceId: undefined as number | undefined,
  title: '',
  task: '',
  stepsText: '',
  operatorName: '李维修',
  guardian: '张巡检',
  plannedStart: '',
  plannedEnd: '',
  noticeText: ''
})
const liveChecks = ref<FiveCheckItem[]>([])

const formSteps = computed(() => form.stepsText.split('\n').map(s => s.trim()).filter(Boolean))

async function openCreate() {
  dialogVisible.value = true
  liveChecks.value = []
  if (!devices.value.length) {
    try {
      const data = await deviceApi.page({ pageNum: 1, pageSize: 100 })
      devices.value = data.records || []
    } catch { /* 设备列表加载失败不阻塞拟票 */ }
  }
}

/** AI 拟票：RAG 规程 + 步骤模板，草稿入框供人工修订。 */
async function aiDraft() {
  drafting.value = true
  try {
    const device = devices.value.find(d => d.id === form.deviceId)
    const result = await ticketApi.aiDraft({
      deviceId: form.deviceId, deviceType: device?.deviceType || '',
      task: form.task || form.title || '停电检修'
    })
    form.stepsText = (result.steps || []).join('\n')
    liveChecks.value = result.fiveCheck || []
    if (!form.title) {
      form.title = `${result.deviceName || device?.deviceName || '配电房设备'}${form.task || '停电检修'}操作票`
    }
    ElMessage.success('AI 拟票完成，请人工核对步骤后再提交')
  } catch (e: any) {
    ElMessage.error(e?.message || 'AI 拟票服务暂不可用，可手工填写步骤')
  } finally {
    drafting.value = false
  }
}

/** 边写边校：手工修订步骤后即时重跑五防。 */
async function recheck() {
  if (!formSteps.value.length) {
    liveChecks.value = []
    return
  }
  liveChecks.value = await ticketApi.check(formSteps.value)
}

async function saveDraft() {
  if (!form.title.trim()) {
    ElMessage.warning('票面标题不能为空')
    return
  }
  if (!formSteps.value.length) {
    ElMessage.warning('请至少填写一步操作步骤')
    return
  }
  saving.value = true
  try {
    await ticketApi.create({
      ticketType: form.ticketType, deviceId: form.deviceId,
      workOrderId: workOrderId.value,
      title: form.title, content: form.task,
      steps: formSteps.value, operatorName: form.operatorName,
      guardian: form.guardian,
      plannedStart: form.plannedStart ? form.plannedStart.replace('T', ' ') + ':00' : null,
      plannedEnd: form.plannedEnd ? form.plannedEnd.replace('T', ' ') + ':00' : null,
      noticeText: form.noticeText || null
    })
    ElMessage.success('草稿票已保存，五防校验结果已随票存档')
    dialogVisible.value = false
    form.title = ''; form.task = ''; form.stepsText = ''; form.noticeText = ''
    load()
  } finally {
    saving.value = false
  }
}

// ---------------- 调用历史票（对齐三种开票方式：AI / 历史票 / 手工） ----------------
const historyList = ref<TicketItem[]>([])
const historyLoading = ref(false)

async function loadHistory() {
  if (!form.deviceId) {
    ElMessage.warning('请先选择关联设备，再调用该设备的历史票')
    return
  }
  historyLoading.value = true
  try {
    historyList.value = await ticketApi.history(form.deviceId, form.ticketType)
    if (!historyList.value.length) ElMessage.info('该设备暂无历史票面，可直接使用 AI 拟票或手工填写')
  } finally {
    historyLoading.value = false
  }
}

function useHistory(row: TicketItem) {
  form.stepsText = parseSteps(row.steps).join('\n')
  if (!form.title) form.title = row.title
  liveChecks.value = parseChecks(row.fiveCheck)
  ElMessage.success(`已调用历史票 ${row.ticketNo} 的步骤，可继续修订`)
}

// ---------------- 现场逐项执行（防跳项漏项） ----------------
const execVisible = ref(false)
const execTicket = ref<TicketItem | null>(null)

function openExec(row: TicketItem) {
  execTicket.value = row
  execVisible.value = true
}

async function confirmCurrent() {
  if (!execTicket.value) return
  const index = confirmedCount(execTicket.value)
  try {
    await ticketApi.confirmStep(execTicket.value.id, index)
    ElMessage.success(`第 ${index + 1} 步已确认执行`)
    execTicket.value = await ticketApi.detail(execTicket.value.id)
    load()
  } catch (e: any) {
    ElMessage.error(e?.message || '确认失败')
  }
}

// ---------------- 票面打印（正式文书，含签字栏） ----------------
function printTicket(t: TicketItem) {
  const checks = parseChecks(t.fiveCheck)
  const steps = parseSteps(t.steps)
  const logs = parseLogs(t.stepLogs)
  const rows = steps.map((s, i) => {
    const log = logs.find(l => l.index === i)
    return `<tr><td>${i + 1}</td><td>${escapeHtml(s)}</td>
      <td>${log ? escapeHtml((log.at || '').replace('T', ' ').slice(0, 16)) : ''}</td>
      <td>${log ? escapeHtml(log.operator || '') : ''}</td></tr>`
  }).join('')
  const checkRows = checks.map(c =>
    `<tr><td>${escapeHtml(c.name)}</td><td class="${c.pass ? 'pass' : 'fail'}">${c.pass ? '通过' : '不通过'}</td>
     <td>${escapeHtml(c.detail || '')}</td></tr>`).join('')
  const html = `
    <h1>${escapeHtml(TYPE_LABEL[t.ticketType] || '两票')}</h1>
    <div class="sub">校园配电房智能运维管理系统 · 依据 GB 26860 / DL 408</div>
    <div class="meta">
      <span>票编号：${escapeHtml(t.ticketNo)}</span>
      <span>关联设备：${escapeHtml(deviceName(t.deviceId))}</span>
      <span>状态：${escapeHtml(STATUS_LABEL[t.status] || t.status)}</span>
    </div>
    <table>
      <tr><th style="width:90px">票面标题</th><td colspan="3">${escapeHtml(t.title)}</td></tr>
      <tr><th>工作内容</th><td colspan="3">${escapeHtml(t.content || '')}</td></tr>
      <tr><th>计划时间</th><td>${escapeHtml((t.plannedStart || '').replace('T', ' '))}</td>
          <th style="width:90px">计划结束</th><td>${escapeHtml((t.plannedEnd || '').replace('T', ' '))}</td></tr>
      <tr><th>停电通知</th><td colspan="3">${escapeHtml(t.noticeText || '无')}</td></tr>
    </table>
    <div class="section">一、操作步骤与执行记录</div>
    <table class="steps">
      <tr><th style="width:40px">序号</th><th>操作内容</th><th style="width:120px">确认时间</th><th style="width:80px">确认人</th></tr>
      ${rows}
    </table>
    <div class="section">二、五防校验结果</div>
    <table>
      <tr><th style="width:210px">校验项</th><th style="width:70px">结果</th><th>说明</th></tr>
      ${checkRows}
    </table>
    <div class="sign">
      <div>签发人：${escapeHtml(t.issuer || '')}</div>
      <div>许可人：${escapeHtml(t.permitter || '')}</div>
      <div>操作人：${escapeHtml(t.operatorName || '')}</div>
      <div>监护人：${escapeHtml(t.guardian || '')}</div>
    </div>
    <div class="foot">打印时间：${new Date().toLocaleString('zh-CN')} · 本票经签发后方可执行，执行完毕须签字归档</div>`
  printHtml(`${TYPE_LABEL[t.ticketType] || '两票'} ${t.ticketNo}`, html)
}

async function loadDevices() {
  if (devices.value.length) return
  try {
    const data = await deviceApi.page({ pageNum: 1, pageSize: 100 })
    devices.value = data.records || []
    deviceMap.value = Object.fromEntries((data.records || []).map((d: any) => [d.id, d.deviceName]))
  } catch { /* 设备列表加载失败不阻塞票面展示 */ }
}

onMounted(async () => {
  await Promise.all([load(), loadDevices()])
  // 由工单详情「开操作票」跳转：自动带出设备并打开拟票框
  if (route.query.workOrderId) {
    const deviceId = route.query.deviceId ? Number(route.query.deviceId) : undefined
    openCreate()
    if (deviceId) form.deviceId = deviceId
  }
})
</script>

<template>
  <div class="page">
    <PageHeader title="两票管理" desc="AI 拟票 × 状态推演 × 实名制衡 × 逐项执行的可信安全作业闭环">
      <el-button type="primary" @click="openCreate">拟票开票</el-button>
    </PageHeader>

    <section class="panel panel--flush">
      <div class="toolbar panel__pad">
        <div class="toolbar__filters">
          <el-select v-model="query.ticketType" placeholder="票类型" clearable style="width:120px" @change="search">
            <el-option label="操作票" value="OPERATION" />
            <el-option label="工作票" value="WORK" />
          </el-select>
          <el-select v-model="query.status" placeholder="票面状态" clearable style="width:130px" @change="search">
            <el-option v-for="[k, v] in Object.entries(STATUS_LABEL)" :key="k" :label="v" :value="k" />
          </el-select>
          <el-button type="primary" @click="search">查询</el-button>
        </div>
        <span class="text-subtle" style="font-size:12px">共 {{ total }} 张票</span>
      </div>

      <el-table :data="list" v-loading="loading" stripe>
        <el-table-column prop="ticketNo" label="票编号" width="170" />
        <el-table-column label="类型" width="90">
          <template #default="{ row }">
            <span class="status-dot" :class="row.ticketType === 'OPERATION' ? 'is-primary' : ''">
              {{ TYPE_LABEL[row.ticketType] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="title" label="票面标题" min-width="220" show-overflow-tooltip />
        <el-table-column label="五防校验" width="100">
          <template #default="{ row }">
            <span class="status-dot" :class="checkAllPass(row) ? 'is-success' : 'is-danger'">
              {{ checkSummary(row) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="operatorName" label="操作人" width="90" />
        <el-table-column prop="guardian" label="监护人" width="90" />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <span class="status-dot" :class="dotTone(row.status)">{{ STATUS_LABEL[row.status] }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="plannedStart" label="计划开始" width="160" />
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button link v-if="row.status === 'DRAFT' && hasRole('ADMIN')" type="primary" @click="issue(row)">签发</el-button>
            <el-button link v-if="row.status === 'ISSUED' && hasRole('ADMIN', 'INSPECTOR')" type="primary" @click="permit(row)">许可</el-button>
            <el-button link v-if="row.status === 'EXECUTING' && canExecute(row)" type="primary" @click="openExec(row)">执行</el-button>
            <el-button link v-if="row.status === 'EXECUTING'" type="warning" :disabled="confirmedCount(row) < parseSteps(row.steps).length" @click="finish(row)">终结</el-button>
            <el-button link v-if="['DRAFT', 'ISSUED'].includes(row.status)" type="danger" @click="cancel(row)">作废</el-button>
            <el-button link @click="printTicket(row)">打印</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="empty-note">暂无票面记录，可点击右上角「拟票开票」，或在智能巡检工作台说「为 2 号高压开关柜开一张操作票」</div>
        </template>
      </el-table>

      <div class="pager">
        <el-pagination layout="total, sizes, prev, pager, next"
                       :total="total" :page-size="query.pageSize" :page-sizes="[10, 20, 50]"
                       :current-page="query.pageNum"
                       @size-change="(s: number) => { query.pageSize = s; search() }"
                       @current-change="(p: number) => { query.pageNum = p; load() }" />
      </div>
    </section>

    <QualificationPanel />

    <!-- 详情抽屉：步骤时间线 + 五防逐项 -->
    <el-drawer :model-value="!!detail" title="票面详情" size="480px" @update:model-value="detail = null">
      <template v-if="detail">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="票编号">{{ detail.ticketNo }}</el-descriptions-item>
          <el-descriptions-item label="类型">{{ TYPE_LABEL[detail.ticketType] }}</el-descriptions-item>
          <el-descriptions-item label="标题">{{ detail.title }}</el-descriptions-item>
          <el-descriptions-item label="签发人">{{ detail.issuer || '—' }}</el-descriptions-item>
          <el-descriptions-item label="关联设备">{{ deviceName(detail.deviceId) }}</el-descriptions-item>
          <el-descriptions-item label="关联工单">{{ detail.workOrderId ? `#${detail.workOrderId}` : '—' }}</el-descriptions-item>
          <el-descriptions-item label="许可人">{{ detail.permitter || '—' }}</el-descriptions-item>
          <el-descriptions-item label="操作人 / 监护人">{{ detail.operatorName || '—' }} / {{ detail.guardian || '—' }}</el-descriptions-item>
          <el-descriptions-item label="计划时间">{{ detail.plannedStart || '—' }} ~ {{ detail.plannedEnd || '—' }}</el-descriptions-item>
          <el-descriptions-item label="停电通知">{{ detail.noticeText || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="timeline-title">五防校验</div>
        <div class="check-list">
          <div v-for="(c, i) in parseChecks(detail.fiveCheck)" :key="i" class="check-item" :class="{ 'is-fail': !c.pass }">
            <span class="check-mark">{{ c.pass ? '✓' : '✗' }}</span>
            <div>
              <div class="check-name">{{ c.name }}</div>
              <div class="check-detail">{{ c.detail }}</div>
            </div>
          </div>
        </div>

        <div class="timeline-title">操作步骤</div>
        <el-timeline>
          <el-timeline-item v-for="(s, i) in parseSteps(detail.steps)" :key="i"
                            :timestamp="stepLogAt(detail, i) ? `第 ${i + 1} 步 · ${(stepLogAt(detail, i)?.at || '').replace('T', ' ').slice(0, 16)} 已确认` : `第 ${i + 1} 步`"
                            :type="stepLogAt(detail, i) ? 'success' : 'primary'" :hollow="!stepLogAt(detail, i)">
            {{ s }}
          </el-timeline-item>
        </el-timeline>

        <div style="display:flex;gap:8px;margin-top:12px">
          <el-button :loading="rehearsing" @click="rehearse(parseSteps(detail.steps))">数字预演</el-button>
          <el-button v-if="detail.status === 'EXECUTING' && canExecute(detail)" type="primary" @click="openExec(detail)">逐项执行</el-button>
          <el-button @click="printTicket(detail)">打印票面</el-button>
        </div>
      </template>
    </el-drawer>

    <!-- 拟票对话框：AI 拟票 + 人工修订 + 五防实时校验 -->
    <el-dialog v-model="dialogVisible" title="拟票开票" width="640px">
      <el-form label-width="90px">
        <el-form-item label="票类型">
          <el-radio-group v-model="form.ticketType">
            <el-radio-button value="OPERATION">操作票</el-radio-button>
            <el-radio-button value="WORK">工作票</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="关联设备">
          <el-select v-model="form.deviceId" placeholder="选择设备（供 AI 拟票定位）" clearable filterable style="width:100%">
            <el-option v-for="d in devices" :key="d.id" :label="`${d.deviceName}（${d.deviceCode}）`" :value="d.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="作业内容">
          <el-input v-model="form.task" placeholder="如：停电检修机械连锁机构" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" plain :loading="drafting" @click="aiDraft">
            AI 拟票（规程模板 + 五防校验）
          </el-button>
          <el-button plain :loading="historyLoading" @click="loadHistory">调用历史票</el-button>
          <el-button plain :loading="rehearsing" @click="rehearse(formSteps)">操作序列数字预演</el-button>
          <span class="text-subtle" style="font-size:12px;margin-left:10px">AI 负责拟、规则负责审，草稿须经签发人核对</span>
        </el-form-item>
        <el-form-item v-if="historyList.length" label="历史票">
          <div class="history-list">
            <div v-for="h in historyList" :key="h.id" class="history-item">
              <span class="mono">{{ h.ticketNo }}</span>
              <span class="history-title">{{ h.title }}</span>
              <el-button link type="primary" size="small" @click="useHistory(h)">调用</el-button>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="票面标题">
          <el-input v-model="form.title" placeholder="票面标题" />
        </el-form-item>
        <el-form-item label="操作步骤">
          <el-input v-model="form.stepsText" type="textarea" :rows="8"
                    placeholder="每行一步，按执行顺序填写" @blur="recheck" />
        </el-form-item>
        <el-form-item v-if="liveChecks.length" label="五防校验">
          <div class="check-list check-list--compact">
            <div v-for="(c, i) in liveChecks" :key="i" class="check-item" :class="{ 'is-fail': !c.pass }">
              <span class="check-mark">{{ c.pass ? '✓' : '✗' }}</span>
              <span class="check-name">{{ c.name }}</span>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="操作人">
          <el-input v-model="form.operatorName" style="width:45%" />
          <span style="margin:0 8px" class="text-subtle">监护人</span>
          <el-input v-model="form.guardian" style="width:45%" />
        </el-form-item>
        <el-form-item label="计划时间">
          <el-date-picker v-model="form.plannedStart" type="datetime" placeholder="计划开始" style="width:48%" value-format="YYYY-MM-DDTHH:mm" />
          <el-date-picker v-model="form.plannedEnd" type="datetime" placeholder="计划结束" style="width:48%;margin-left:4%" value-format="YYYY-MM-DDTHH:mm" />
        </el-form-item>
        <el-form-item label="停电通知">
          <el-input v-model="form.noticeText" placeholder="计划停电作业应提前 24 小时发布停电通知（可选）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveDraft">保存草稿</el-button>
      </template>
    </el-dialog>

    <!-- 逐项执行：服务端强制顺序，跳项/漏项被拒绝 -->
    <el-dialog v-model="execVisible" title="现场逐项执行（防跳项漏项）" width="560px">
      <template v-if="execTicket">
        <div class="exec-head">
          <span class="mono">{{ execTicket.ticketNo }}</span>
          <span class="text-subtle">已执行 {{ confirmedCount(execTicket) }} / {{ parseSteps(execTicket.steps).length }} 步</span>
        </div>
        <div class="exec-list">
          <div v-for="(s, i) in parseSteps(execTicket.steps)" :key="i" class="exec-item"
               :class="{ 'is-done': i < confirmedCount(execTicket), 'is-current': i === confirmedCount(execTicket) }">
            <span class="exec-no">{{ i + 1 }}</span>
            <div class="exec-body">
              <div class="exec-text">{{ s }}</div>
              <div v-if="stepLogAt(execTicket, i)" class="exec-meta">
                {{ (stepLogAt(execTicket, i)?.at || '').replace('T', ' ').slice(0, 16) }}
                · {{ stepLogAt(execTicket, i)?.operator || '—' }}
              </div>
            </div>
          </div>
        </div>
      </template>
      <template #footer>
        <el-button @click="execVisible = false">关闭</el-button>
        <el-button type="primary"
                   :disabled="!execTicket || confirmedCount(execTicket) >= parseSteps(execTicket?.steps).length"
                   @click="confirmCurrent">
          确认执行当前步
        </el-button>
      </template>
    </el-dialog>

    <!-- 数字预演：逐步展示操作后的状态快照，风险精确定位到步骤 -->
    <el-dialog v-model="rehearsalVisible" title="操作序列数字预演" width="760px" top="5vh">
      <template v-if="rehearsal">
        <el-alert :title="rehearsal.assumption" type="info" :closable="false" show-icon />
        <div class="rehearsal-summary">
          <span class="status-dot" :class="rehearsal.passed ? 'is-success' : 'is-danger'">
            {{ rehearsal.passed ? '票面逻辑预演通过' : `发现 ${rehearsal.riskCount} 处执行风险` }}
          </span>
          <span>仅做逻辑复核，不下发任何设备控制指令</span>
        </div>
        <div class="rehearsal-list">
          <div v-for="item in rehearsal.steps" :key="item.index" class="rehearsal-item" :class="{ 'has-risk': item.risk }">
            <div class="rehearsal-no">{{ item.index + 1 }}</div>
            <div class="rehearsal-content">
              <div class="rehearsal-step">{{ item.step }}</div>
              <div class="state-grid">
                <span>断路器 <b>{{ item.state.breaker }}</b></span>
                <span>隔离开关 <b>{{ item.state.isolator }}</b></span>
                <span>接地 <b>{{ item.state.ground }}</b></span>
                <span>验电 <b>{{ item.state.voltageVerified ? '已确认' : '未确认' }}</b></span>
                <span>现场措施 <b>{{ item.state.fenced ? '已布置' : '未布置' }}</b></span>
              </div>
              <div v-if="item.risk" class="risk-text">{{ item.risk }}</div>
            </div>
          </div>
        </div>
        <div class="rehearsal-boundary">{{ rehearsal.boundary }}</div>
      </template>
      <template #footer><el-button type="primary" @click="rehearsalVisible = false">完成复核</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.panel__pad { padding: 16px 20px; border-bottom: 1px solid var(--border-soft); }
.pager { padding: 14px 20px; display: flex; justify-content: flex-end; }
.timeline-title { font-size: 13px; font-weight: 600; color: var(--text); margin: 20px 0 12px; }
.check-list { display: flex; flex-direction: column; gap: 10px; }
.check-list--compact { gap: 4px; width: 100%; }
.check-item { display: flex; gap: 10px; align-items: flex-start; }
.check-mark {
  flex: none; width: 18px; height: 18px; border-radius: 50%;
  display: inline-flex; align-items: center; justify-content: center;
  font-size: 11px; color: #fff; background: var(--el-color-success);
}
.check-item.is-fail .check-mark { background: var(--el-color-danger); }
.check-name { font-size: 13px; color: var(--text); }
.check-detail { font-size: 12px; color: var(--text-subtle, #8a93a3); margin-top: 2px; }
.history-list { width: 100%; display: flex; flex-direction: column; gap: 6px; }
.history-item { display: flex; align-items: center; gap: 10px; font-size: 13px; }
.history-title { flex: 1; color: var(--text-subtle, #8a93a3); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.exec-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.exec-list { display: flex; flex-direction: column; gap: 8px; max-height: 420px; overflow: auto; }
.exec-item { display: flex; gap: 10px; padding: 10px 12px; border: 1px solid var(--border-soft); border-radius: 8px; opacity: .55; }
.exec-item.is-done { opacity: 1; border-color: var(--el-color-success); }
.exec-item.is-current { opacity: 1; border-color: var(--el-color-primary); box-shadow: 0 0 0 1px var(--el-color-primary) inset; }
.exec-no {
  flex: none; width: 22px; height: 22px; border-radius: 50%; background: var(--border-soft);
  display: inline-flex; align-items: center; justify-content: center; font-size: 11px; color: var(--text);
}
.exec-item.is-done .exec-no { background: var(--el-color-success); color: #fff; }
.exec-item.is-current .exec-no { background: var(--el-color-primary); color: #fff; }
.exec-text { font-size: 13px; color: var(--text); }
.exec-meta { font-size: 12px; color: var(--text-subtle, #8a93a3); margin-top: 2px; }
.rehearsal-summary { display:flex; justify-content:space-between; gap:16px; align-items:center; margin:16px 0; color:var(--text-subtle); font-size:12px; }
.rehearsal-list { display:flex; flex-direction:column; gap:8px; max-height:52vh; overflow:auto; }
.rehearsal-item { display:flex; gap:12px; padding:12px; border:1px solid var(--border-soft); border-radius:8px; background:var(--bg-soft, #f8fafc); }
.rehearsal-item.has-risk { border-color:var(--el-color-danger); background:var(--el-color-danger-light-9); }
.rehearsal-no { flex:none; width:26px; height:26px; border-radius:50%; display:grid; place-items:center; background:var(--text); color:#fff; font-size:12px; }
.rehearsal-content { flex:1; min-width:0; }
.rehearsal-step { color:var(--text); font-size:13px; line-height:1.6; }
.state-grid { display:flex; flex-wrap:wrap; gap:6px 16px; margin-top:8px; color:var(--text-subtle); font-size:11px; }
.state-grid b { color:var(--text); font-weight:600; margin-left:3px; }
.risk-text { margin-top:8px; color:var(--el-color-danger); font-size:12px; font-weight:600; }
.rehearsal-boundary { margin-top:14px; padding-top:12px; border-top:1px solid var(--border-soft); color:var(--text-subtle); font-size:12px; }
</style>
