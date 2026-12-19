<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ticketApi, userApi, workOrderApi, type UserListItem } from '../api'
import PageHeader from '../components/PageHeader.vue'
import { getAuth, hasRole } from '../utils/auth'
import { exportCsv } from '../utils/export'
import { loadJSON, saveJSON } from '../utils/storage'
import { ORDER_STATUS_LABEL, PRIORITY_LABEL, label } from '../utils/options'

const list = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const detail = ref<any>(null)
/** 该工单关联的工作票/操作票（安全措施票联动）。 */
const relatedTickets = ref<any[]>([])
const router = useRouter()
const finishVisible = ref(false)
const finishTarget = ref<any>(null)
const finishSaving = ref(false)
const finishForm = reactive({ remark: '', causeAnalysis: '', spareParts: '' })
const repairers = ref<UserListItem[]>([])
const assignVisible = ref(false)
const assignTarget = ref<any>(null)
const assignName = ref('')
const assignLoading = ref(false)

function slaText(row: any) {
  if (row.status === 'CLOSED') return row.slaMissed ? '超期闭环' : '按期闭环'
  if (row.slaOverdue) {
    const late = Math.abs(Number(row.slaRemainingHours || 0))
    return late > 0 ? `已超期 ${late}h` : '已超期'
  }
  const remain = Number(row.slaRemainingHours)
  return Number.isFinite(remain) ? `剩余 ${Math.max(0, remain)}h` : '—'
}
function slaTone(row: any) {
  if (row.status === 'CLOSED') return row.slaMissed ? 'is-danger' : 'is-success'
  return row.slaOverdue ? 'is-danger' : 'is-warning'
}

const QUERY_KEY = 'pi-workorder-query'
const query = reactive(Object.assign(
  { status: '', assignee: '', pageNum: 1, pageSize: 10 },
  loadJSON(QUERY_KEY, {})
))
const STATUS_OPTIONS = Object.entries(ORDER_STATUS_LABEL)

function dotTone(s: string) {
  return s === 'CLOSED' ? 'is-success' : s === 'ACCEPTING' ? 'is-primary' : s === 'HANDLING' ? 'is-warning' : ''
}

function canOperate(row: any) {
  return !!getAuth()?.realName && getAuth()?.realName === row.assignee
}

function workflow(row: any) {
  return [
    { label: '创建工单', time: row.createTime, done: true },
    { label: '派发处理', time: row.assignTime, done: !!row.assignTime },
    { label: '开始处理', time: row.handleTime, done: !!row.handleTime },
    { label: '处理完成', time: row.finishTime, done: !!row.finishTime },
    { label: '验收闭环', time: row.acceptTime, done: !!row.acceptTime }
  ]
}

async function load() {
  loading.value = true
  try {
    const data = await workOrderApi.page({ status: query.status, assignee: query.assignee, pageNum: query.pageNum, pageSize: query.pageSize })
    list.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function search() {
  query.pageNum = 1
  saveJSON(QUERY_KEY, { status: query.status, assignee: query.assignee, pageSize: query.pageSize })
  load()
}

function exportList() {
  if (!list.value.length) {
    ElMessage.warning('当前没有可导出的数据')
    return
  }
  exportCsv('维修工单', [
    { key: 'orderNo', label: '工单编号' },
    { key: 'title', label: '标题' },
    { key: 'content', label: '工单内容' },
    { key: 'assignee', label: '处理人' },
    { key: 'priorityLabel', label: '优先级' },
    { key: 'statusLabel', label: '状态' },
    { key: 'createTime', label: '创建时间' },
    { key: 'finishTime', label: '完成时间' },
    { key: 'acceptTime', label: '验收时间' }
  ], list.value.map(o => ({
    ...o, priorityLabel: label(PRIORITY_LABEL, o.priority), statusLabel: label(ORDER_STATUS_LABEL, o.status)
  })))
  ElMessage.success('已导出当前页数据')
}

async function openDetail(row: any) {
  detail.value = row
  relatedTickets.value = []
  try {
    const full = await workOrderApi.detail(row.id)
    if (full) detail.value = full
  } catch {
    // 详情接口失败时回退为列表行数据
  }
  try {
    relatedTickets.value = await ticketApi.byWorkOrder(row.id)
  } catch {
    relatedTickets.value = []
  }
}

/** 由工单发起开票：高压设备消缺必须配套操作票/工作票（严禁无票工作）。 */
function openTicket(row: any) {
  router.push({ path: '/ticket', query: { workOrderId: row.id, deviceId: row.deviceId } })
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

async function openAssign(row: any) {
  if (!repairers.value.length) {
    try { repairers.value = await userApi.getRepairers() } catch { repairers.value = [] }
  }
  if (!repairers.value.length) {
    ElMessage.warning('当前没有在用维修人员，请先在用户与权限中审批维修员账号')
    return
  }
  assignTarget.value = row
  assignName.value = repairers.value.some(r => r.realName === row.assignee) ? row.assignee : repairers.value[0].realName
  assignVisible.value = true
}

async function submitAssign() {
  if (!assignTarget.value || !assignName.value) { ElMessage.warning('请选择处理人'); return }
  assignLoading.value = true
  try {
    await workOrderApi.assign(assignTarget.value.id, assignName.value)
    ElMessage.success(`已派发给 ${assignName.value}`)
    assignVisible.value = false
    await load()
  } catch { /* 拦截器已提示 */ } finally {
    assignLoading.value = false
  }
}

function handle(row: any) {
  run(() => workOrderApi.handle(row.id), '已开始处理')
}

function finish(row: any) {
  finishTarget.value = row
  finishForm.remark = ''
  finishForm.causeAnalysis = ''
  finishForm.spareParts = ''
  finishVisible.value = true
}

async function submitFinish() {
  if (!finishTarget.value) return
  if (finishForm.remark.trim().length < 4) { ElMessage.warning('请填写处理结果与复测结论'); return }
  if (finishForm.causeAnalysis.trim().length < 4) { ElMessage.warning('请填写故障原因分析'); return }
  finishSaving.value = true
  try {
    await workOrderApi.finish(finishTarget.value.id, finishForm.remark.trim(),
      finishForm.causeAnalysis.trim(), finishForm.spareParts.trim() || undefined)
    ElMessage.success('处理记录已提交，等待管理员验收')
    finishVisible.value = false
    await load()
  } catch { /* 请求错误已由拦截器提示 */ } finally {
    finishSaving.value = false
  }
}

function accept(row: any) {
  run(async () => {
    const { value } = await ElMessageBox.prompt('请填写验收结论与遗留问题（无遗留请写“无”）', '验收闭环', {
      inputValue: '设备复测正常，现场清理完毕，无遗留问题',
      inputType: 'textarea',
      inputValidator: (v: string) => (v && v.trim().length >= 4 ? true : '验收结论至少 4 个字')
    })
    await workOrderApi.acceptWithNote(row.id, value.trim())
  }, '已验收闭环')
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="工单闭环" desc="缺陷转工单后的派发、处理与验收闭环管理">
      <el-button @click="exportList">导出</el-button>
    </PageHeader>

    <section class="panel panel--flush">
      <div class="toolbar panel__pad">
        <div class="toolbar__filters">
          <el-select v-model="query.status" placeholder="工单状态" clearable style="width:140px" @change="search">
            <el-option v-for="[k, v] in STATUS_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
          <el-input v-model="query.assignee" placeholder="处理人" clearable style="width:140px" @keyup.enter="search" />
          <el-button type="primary" @click="search">查询</el-button>
        </div>
        <span class="text-subtle" style="font-size:12px">共 {{ total }} 条工单</span>
      </div>

      <el-table :data="list" v-loading="loading" stripe>
        <el-table-column prop="orderNo" label="工单编号" width="160" />
        <el-table-column prop="title" label="标题" min-width="180" show-overflow-tooltip />
        <el-table-column prop="assignee" label="处理人" width="82" />
        <el-table-column label="优先级" width="82">
          <template #default="{ row }">
            <span class="status-dot" :class="row.priority === 'URGENT' ? 'is-danger' : row.priority === 'HIGH' ? 'is-warning' : ''">
              {{ label(PRIORITY_LABEL, row.priority) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="响应目标" width="122">
          <template #default="{ row }">
            <span class="status-dot" :class="slaTone(row)">{{ slaText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <span class="status-dot" :class="dotTone(row.status)">{{ label(ORDER_STATUS_LABEL, row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="152" />
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button link v-if="row.status === 'CREATED' && hasRole('ADMIN', 'INSPECTOR')" type="primary" @click="openAssign(row)">派发</el-button>
            <el-button link v-if="row.status === 'ASSIGNED' && canOperate(row)" type="primary" @click="handle(row)">开始处理</el-button>
            <el-button link v-if="row.status === 'HANDLING' && canOperate(row)" type="warning" @click="finish(row)">处理完成</el-button>
            <!-- 验收闭环是管理员职责，其他角色不展示 -->
            <el-button link v-if="row.status === 'ACCEPTING' && hasRole('ADMIN')" type="success" @click="accept(row)">验收</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="empty-note">暂无工单记录，可在「缺陷管理」中将缺陷转为维修工单</div>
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

    <el-dialog v-model="assignVisible" title="派发工单" width="440px" destroy-on-close>
      <div v-if="assignTarget" class="finish-context">
        <span class="mono">{{ assignTarget.orderNo }}</span>
        <span>{{ assignTarget.title }}</span>
      </div>
      <el-form label-position="top">
        <el-form-item label="处理人" required>
          <el-select v-model="assignName" style="width:100%" filterable placeholder="仅显示已审批、在用维修人员">
            <el-option v-for="u in repairers" :key="u.id"
                       :label="`${u.realName}（@${u.username}）`" :value="u.realName" />
          </el-select>
        </el-form-item>
      </el-form>
      <div class="finish-note">只能派给已实名审批且在用的维修人员；停用或调岗人员不会出现在列表中。</div>
      <template #footer>
        <el-button @click="assignVisible = false">取消</el-button>
        <el-button type="primary" :loading="assignLoading" @click="submitAssign">确认派发</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="finishVisible" title="提交检修闭环记录" width="560px" :close-on-click-modal="false" destroy-on-close>
      <div v-if="finishTarget" class="finish-context">
        <span class="mono">{{ finishTarget.orderNo }}</span>
        <span>{{ finishTarget.title }}</span>
        <span class="text-subtle">{{ slaText(finishTarget) }}</span>
      </div>
      <el-form label-position="top">
        <el-form-item label="故障原因分析" required>
          <el-input v-model="finishForm.causeAnalysis" type="textarea" :rows="2"
                    placeholder="如：柜内湿度偏高导致端子氧化，接触电阻增大" />
        </el-form-item>
        <el-form-item label="处理结果与复测结论" required>
          <el-input v-model="finishForm.remark" type="textarea" :rows="3"
                    placeholder="如：更换氧化端子并复紧，回路电阻测试 42μΩ，三相不平衡度 2.1%，合格" />
        </el-form-item>
        <el-form-item label="更换备件与材料">
          <el-input v-model="finishForm.spareParts" placeholder="如：接线端子 3 只、绝缘胶带 1 卷；未更换填“无”" />
        </el-form-item>
      </el-form>
      <div class="finish-note">提交后进入待验收状态；关联两票未终结或缺陷未消除时，管理员不能验收闭环。</div>
      <template #footer>
        <el-button @click="finishVisible = false">取消</el-button>
        <el-button type="primary" :loading="finishSaving" @click="submitFinish">提交并等待验收</el-button>
      </template>
    </el-dialog>

    <el-drawer :model-value="!!detail" title="工单详情" size="460px" @update:model-value="detail = null">
      <template v-if="detail">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="工单编号">{{ detail.orderNo }}</el-descriptions-item>
          <el-descriptions-item label="标题">{{ detail.title }}</el-descriptions-item>
          <el-descriptions-item label="处理人">{{ detail.assignee || '—' }}</el-descriptions-item>
          <el-descriptions-item label="优先级">{{ label(PRIORITY_LABEL, detail.priority) }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ label(ORDER_STATUS_LABEL, detail.status) }}</el-descriptions-item>
          <el-descriptions-item label="工单内容">{{ detail.content || '—' }}</el-descriptions-item>
          <el-descriptions-item label="响应目标">{{ detail.slaDueTime ? `${detail.slaDueTime}（${slaText(detail)}）` : '—' }}</el-descriptions-item>
          <el-descriptions-item label="开始处理">{{ detail.handleTime || '—' }}</el-descriptions-item>
          <el-descriptions-item label="处理结果">{{ detail.remark || '—' }}</el-descriptions-item>
          <el-descriptions-item label="故障原因">{{ detail.causeAnalysis || '—' }}</el-descriptions-item>
          <el-descriptions-item label="更换备件">{{ detail.spareParts || '无' }}</el-descriptions-item>
          <el-descriptions-item label="验收结论">{{ detail.acceptanceNote || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="timeline-title">流转记录</div>
        <el-timeline>
          <el-timeline-item v-for="(n, i) in workflow(detail)" :key="i"
                            :timestamp="n.time || '—'" :type="n.done ? 'primary' : 'info'"
                            :hollow="!n.done">
            {{ n.label }}
          </el-timeline-item>
        </el-timeline>

        <div class="timeline-title">关联两票</div>
        <div v-if="relatedTickets.length" class="ticket-links">
          <div v-for="t in relatedTickets" :key="t.id" class="ticket-link">
            <span class="status-dot" :class="t.status === 'FINISHED' ? 'is-success' : t.status === 'EXECUTING' ? 'is-primary' : 'is-warning'">
              {{ t.ticketType === 'OPERATION' ? '操作票' : '工作票' }}
            </span>
            <span class="mono">{{ t.ticketNo }}</span>
            <span class="ticket-link__title">{{ t.title }}</span>
          </div>
        </div>
        <div v-else class="empty-note" style="padding:0 0 8px">该工单尚未关联票面——涉及高压设备停送电作业须开票</div>
        <el-button size="small" plain @click="openTicket(detail)">开操作票 / 工作票</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.panel__pad { padding: 16px 20px; border-bottom: 1px solid var(--border-soft); }
.pager { padding: 14px 20px; display: flex; justify-content: flex-end; }
.timeline-title { font-size: 13px; font-weight: 600; color: var(--text); margin: 20px 0 12px; }
.finish-context { display: flex; align-items: baseline; gap: 12px; flex-wrap: wrap; padding: 10px 12px; margin-bottom: 16px; background: var(--bg-subtle); border-left: 2px solid #b0621c; font-size: 11px; color: var(--text); }
.finish-note { padding: 9px 11px; background: var(--bg-subtle); border-left: 2px solid var(--border-strong); font-size: 10px; line-height: 1.7; color: var(--text-subtle); }
.ticket-links { display: flex; flex-direction: column; gap: 8px; margin-bottom: 10px; }
.ticket-link { display: flex; align-items: center; gap: 10px; font-size: 13px; }
.ticket-link__title { color: var(--text-subtle, #8a93a3); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>