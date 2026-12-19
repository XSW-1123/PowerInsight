<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { defectApi, deviceApi, userApi, workOrderApi } from '../api'
import PageHeader from '../components/PageHeader.vue'
import { exportCsv } from '../utils/export'
import { loadJSON, saveJSON } from '../utils/storage'
import { DEFECT_LEVEL_LABEL, DEFECT_STATUS_LABEL, DEFECT_TYPE_LABEL, label } from '../utils/options'

const QUERY_KEY = 'pi-defect-query'

const list = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const batchRunning = ref(false)
const deviceNames = ref<Record<number, string>>({})
const detail = ref<any>(null)
const selection = ref<any[]>([])
/** 相似历史缺陷（处置经验），打开详情时按相似度检索。 */
const similarList = ref<any[]>([])
const similarLoading = ref(false)

async function openDetail(row: any) {
  detail.value = row
  similarList.value = []
  similarLoading.value = true
  try {
    similarList.value = await defectApi.similar(row.id)
  } catch {
    similarList.value = []
  } finally {
    similarLoading.value = false
  }
}

const query = reactive(Object.assign(
  { defectLevel: '', status: '', pageNum: 1, pageSize: 10 },
  loadJSON(QUERY_KEY, {})
))
const LEVEL_OPTIONS = Object.entries(DEFECT_LEVEL_LABEL)
const STATUS_OPTIONS = Object.entries(DEFECT_STATUS_LABEL)
const TYPE_OPTIONS = Object.entries(DEFECT_TYPE_LABEL).filter(([k]) => k !== 'NORMAL')

/** 人工上报缺陷：数据库 source=MANUAL 通道此前没有界面入口。 */
const reportVisible = ref(false)
const reportSaving = ref(false)
const reportForm = reactive({ deviceId: undefined as number | undefined, defectType: 'RUST', defectLevel: 'GENERAL', description: '', suggestion: '' })

/** 缺陷转工单的处理人：从维修人员列表下拉选择，加载失败时回退默认值。 */
const repairers = ref<Array<{ id: number; username: string; realName: string; role: string }>>([])
const assignee = ref('李维修')

async function loadRepairers() {
  try {
    const data = await userApi.getRepairers()
    repairers.value = data || []
    if (repairers.value.length) assignee.value = repairers.value[0].realName
  } catch {
    // 维修人列表拉取失败：保持默认「李维修」，不阻塞开单
  }
}

function openReport() {
  // 默认不关联设备，由上报人显式选择，避免误登记到 1 号设备
  Object.assign(reportForm, { deviceId: undefined, defectType: 'RUST', defectLevel: 'GENERAL', description: '', suggestion: '' })
  reportVisible.value = true
}

async function submitReport() {
  if (!reportForm.description.trim()) {
    ElMessage.warning('请填写缺陷描述')
    return
  }
  reportSaving.value = true
  try {
    await defectApi.report({
      deviceId: reportForm.deviceId ?? null,
      defectType: reportForm.defectType,
      defectLevel: reportForm.defectLevel,
      source: 'MANUAL',
      description: reportForm.description.trim(),
      suggestion: reportForm.suggestion.trim() || null
    })
    ElMessage.success('缺陷已登记')
    reportVisible.value = false
    search()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  } finally {
    reportSaving.value = false
  }
}

const hasFilter = computed(() => !!(query.defectLevel || query.status))
const closableSelection = computed(() => selection.value.filter(r => r.status !== 'CLOSED'))
/** 维修人下拉选项：无可选项时回退默认「李维修」。 */
const assigneeOptions = computed(() =>
  repairers.value.length ? repairers.value.map(r => r.realName) : ['李维修'])

function deviceName(id: number | null) {
  if (id == null) return '未关联设备'
  return deviceNames.value[id] || `设备#${id}`
}

function nextStatus(status: string) {
  if (status === 'OPEN') return 'HANDLING'
  if (status === 'HANDLING') return 'CLOSED'
  return null
}

function dotTone(status: string) {
  return status === 'CLOSED' ? 'is-success' : status === 'HANDLING' ? 'is-primary' : 'is-danger'
}

function persistQuery() {
  saveJSON(QUERY_KEY, { defectLevel: query.defectLevel, status: query.status, pageSize: query.pageSize })
}

async function load() {
  loading.value = true
  try {
    const data = await defectApi.page({
      defectLevel: query.defectLevel, status: query.status,
      pageNum: query.pageNum, pageSize: query.pageSize
    })
    list.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

async function loadDeviceNames() {
  try {
    const data = await deviceApi.page({ pageNum: 1, pageSize: 100 })
    const map: Record<number, string> = {}
    for (const d of data.records || []) map[d.id] = d.deviceName
    deviceNames.value = map
  } catch {
    // 忽略
  }
}

function search() {
  query.pageNum = 1
  persistQuery()
  load()
}

function resetQuery() {
  query.defectLevel = ''
  query.status = ''
  search()
}

function exportList() {
  if (!list.value.length) {
    ElMessage.warning('当前没有可导出的数据')
    return
  }
  exportCsv('缺陷记录', [
    { key: 'defectNo', label: '缺陷编号' },
    { key: 'deviceName', label: '关联设备' },
    { key: 'typeLabel', label: '缺陷类型' },
    { key: 'levelLabel', label: '缺陷等级' },
    { key: 'sourceLabel', label: '来源' },
    { key: 'description', label: '缺陷描述' },
    { key: 'suggestion', label: '处置建议' },
    { key: 'statusLabel', label: '状态' },
    { key: 'createTime', label: '上报时间' }
  ], list.value.map(d => ({
    ...d,
    deviceName: deviceName(d.deviceId),
    typeLabel: label(DEFECT_TYPE_LABEL, d.defectType),
    levelLabel: label(DEFECT_LEVEL_LABEL, d.defectLevel),
    sourceLabel: d.source === 'AI' ? 'AI 识别' : '人工上报',
    statusLabel: label(DEFECT_STATUS_LABEL, d.status)
  })))
  ElMessage.success('已导出当前页数据')
}

async function advance(row: any) {
  const target = nextStatus(row.status)
  if (!target) return
  try {
    await defectApi.updateStatus(row.id, target)
    ElMessage.success('缺陷状态已更新')
    load()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  }
}

/** 批量闭环：逐条调用状态更新接口，汇总结果。 */
async function batchClose() {
  const rows = closableSelection.value
  if (!rows.length) {
    ElMessage.warning('请选择未闭环的缺陷')
    return
  }
  try {
    await ElMessageBox.confirm(`确认将选中的 ${rows.length} 条缺陷标记为已闭环？`, '批量闭环', { type: 'warning' })
  } catch {
    return
  }
  batchRunning.value = true
  // 并发提交，避免逐条串行等待
  const results = await Promise.allSettled(rows.map(row => defectApi.updateStatus(row.id, 'CLOSED')))
  const ok = results.filter(r => r.status === 'fulfilled').length
  const fail = results.length - ok
  batchRunning.value = false
  if (fail === 0) ElMessage.success(`已闭环 ${ok} 条缺陷`)
  else ElMessage.warning(`闭环成功 ${ok} 条，失败 ${fail} 条`)
  load()
}

async function toWorkOrder(row: any) {
  const priority = row.defectLevel === 'CRITICAL' ? 'URGENT' : row.defectLevel === 'SERIOUS' ? 'HIGH' : 'MIDDLE'
  try {
    await workOrderApi.createFromDefect({
      defectId: row.id,
      deviceId: row.deviceId,
      title: `${label(DEFECT_TYPE_LABEL, row.defectType)}处理：${deviceName(row.deviceId)}`,
      content: row.suggestion || row.description || '请按规程处理',
      assignee: assignee.value,
      priority
    })
    ElMessage.success('已生成维修工单，可在「工单闭环」中跟踪')
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  }
}

onMounted(async () => {
  query.pageNum = 1
  await Promise.all([load(), loadDeviceNames(), loadRepairers()])
})
</script>

<template>
  <div class="page">
    <PageHeader title="缺陷管理" desc="AI 与人工上报缺陷的登记、分级与处置闭环">
      <el-button @click="exportList">导出</el-button>
      <el-button type="primary" plain @click="openReport">人工上报</el-button>
      <el-button type="primary" :disabled="!closableSelection.length" :loading="batchRunning" @click="batchClose">
        批量闭环{{ closableSelection.length ? `（${closableSelection.length}）` : '' }}
      </el-button>
    </PageHeader>

    <section class="panel panel--flush">
      <div class="toolbar panel__pad">
        <div class="toolbar__filters">
          <el-select v-model="query.defectLevel" placeholder="缺陷等级" clearable style="width:130px" @change="search">
            <el-option v-for="[k, v] in LEVEL_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
          <el-select v-model="query.status" placeholder="处理状态" clearable style="width:130px" @change="search">
            <el-option v-for="[k, v] in STATUS_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
          <el-button type="primary" @click="search">查询</el-button>
          <el-button @click="resetQuery">重置</el-button>
        </div>
        <span class="text-subtle" style="font-size:12px">共 {{ total }} 条缺陷</span>
      </div>

      <el-table :data="list" v-loading="loading" stripe @selection-change="(rows: any[]) => selection = rows">
        <el-table-column type="selection" width="46" />
        <el-table-column prop="defectNo" label="缺陷编号" width="180" />
        <el-table-column label="设备" min-width="150">
          <template #default="{ row }">{{ deviceName(row.deviceId) }}</template>
        </el-table-column>
        <el-table-column label="类型" width="100">
          <template #default="{ row }">{{ label(DEFECT_TYPE_LABEL, row.defectType) }}</template>
        </el-table-column>
        <el-table-column label="等级" width="90">
          <template #default="{ row }">
            <span class="status-dot" :class="row.defectLevel === 'CRITICAL' ? 'is-danger' : row.defectLevel === 'SERIOUS' ? 'is-warning' : ''">
              {{ label(DEFECT_LEVEL_LABEL, row.defectLevel) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="缺陷描述" min-width="220" show-overflow-tooltip />
        <el-table-column label="消缺时限" width="120">
          <template #default="{ row }">
            <span v-if="row.status === 'CLOSED'" class="text-subtle" style="font-size:12px">已闭环</span>
            <span v-else-if="row.slaOverdue" class="sla sla--over">已超期</span>
            <span v-else-if="row.slaRemainingHours != null" class="sla" :class="{ 'sla--soon': row.slaRemainingHours < 24 }">
              剩 {{ row.slaRemainingHours >= 24 ? Math.floor(row.slaRemainingHours / 24) + ' 天' : row.slaRemainingHours + ' 小时' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="上报时间" width="170" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <span class="status-dot" :class="dotTone(row.status)">{{ label(DEFECT_STATUS_LABEL, row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button link v-if="nextStatus(row.status)" :type="row.status === 'OPEN' ? 'danger' : 'success'" @click="advance(row)">
              {{ row.status === 'OPEN' ? '开始处理' : '标记闭环' }}
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="empty-note">
            {{ hasFilter ? '未找到符合条件的缺陷' : '暂无缺陷记录' }}
            <div v-if="hasFilter" style="margin-top:10px">
              <el-button size="small" @click="resetQuery">清除筛选条件</el-button>
            </div>
          </div>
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

    <el-drawer :model-value="!!detail" title="缺陷详情" size="460px" @update:model-value="detail = null">
      <el-descriptions v-if="detail" :column="1" border>
        <el-descriptions-item label="缺陷编号">{{ detail.defectNo }}</el-descriptions-item>
        <el-descriptions-item label="关联设备">{{ deviceName(detail.deviceId) }}</el-descriptions-item>
        <el-descriptions-item label="缺陷类型">{{ label(DEFECT_TYPE_LABEL, detail.defectType) }}</el-descriptions-item>
        <el-descriptions-item label="缺陷等级">{{ label(DEFECT_LEVEL_LABEL, detail.defectLevel) }}</el-descriptions-item>
        <el-descriptions-item label="来源">{{ detail.source === 'AI' ? 'AI 识别' : '人工上报' }}</el-descriptions-item>
        <el-descriptions-item label="置信度">
          {{ detail.aiConfidence != null ? Number(detail.aiConfidence).toFixed(2) : '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="图片地址">
          <span class="text-muted" style="font-size:12px;word-break:break-all">{{ detail.imageUrl || '—' }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="缺陷描述">{{ detail.description || '—' }}</el-descriptions-item>
        <el-descriptions-item label="处置建议">{{ detail.suggestion || '—' }}</el-descriptions-item>
        <el-descriptions-item label="当前状态">{{ label(DEFECT_STATUS_LABEL, detail.status) }}</el-descriptions-item>
        <el-descriptions-item label="上报时间">{{ detail.createTime }}</el-descriptions-item>
      </el-descriptions>

      <div class="similar-head">
        <span class="similar-title">相似历史案例</span>
        <span class="text-muted" style="font-size:12px">按缺陷类型 / 同设备 / 描述相似度检索</span>
      </div>
      <div v-if="similarLoading" class="empty-note" style="padding:0">检索中…</div>
      <div v-else-if="similarList.length" class="similar-list">
        <div v-for="s in similarList" :key="s.id" class="similar-item">
          <div class="similar-item__top">
            <span class="mono">{{ s.defectNo }}</span>
            <span class="similar-score">相似度 {{ s.score }}</span>
            <span v-if="s.closeHours != null" class="similar-hours">处置耗时 {{ s.closeHours }}h</span>
          </div>
          <div class="similar-desc">{{ s.description }}</div>
          <div v-if="s.suggestion" class="similar-sug">处置经验：{{ s.suggestion }}</div>
          <div class="similar-meta">{{ s.deviceName || '未关联设备' }} · {{ label(DEFECT_TYPE_LABEL, s.defectType) }} · {{ label(DEFECT_STATUS_LABEL, s.status) }}</div>
        </div>
      </div>
      <div v-else class="empty-note" style="padding:0">暂无足够相似的历史案例</div>
      <template #footer>
        <div class="drawer-footer">
          <span class="drawer-footer__label">处理人</span>
          <el-select v-model="assignee" size="small" style="width:150px"
                     :placeholder="repairers.length ? '' : '未取到维修人，默认李维修'">
            <el-option v-for="name in assigneeOptions" :key="name" :label="name" :value="name" />
          </el-select>
          <el-button style="margin-left:auto" @click="detail = null">关闭</el-button>
          <el-button type="primary" :disabled="!detail || detail.status === 'CLOSED'"
                     @click="toWorkOrder(detail)">
            生成维修工单
          </el-button>
        </div>
      </template>
    </el-drawer>

    <el-dialog v-model="reportVisible" title="人工上报缺陷" width="460px">
      <el-form label-width="80px">
        <el-form-item label="关联设备">
          <el-select v-model="reportForm.deviceId" :placeholder="Object.keys(deviceNames).length ? '未关联设备' : '设备列表加载失败，可不关联'" clearable style="width:100%">
            <el-option v-for="(name, id) in deviceNames" :key="id" :label="name" :value="Number(id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="缺陷类型">
          <el-select v-model="reportForm.defectType" style="width:100%">
            <el-option v-for="[k, v] in TYPE_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="缺陷等级">
          <el-select v-model="reportForm.defectLevel" style="width:100%">
            <el-option v-for="[k, v] in LEVEL_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="缺陷描述">
          <el-input v-model="reportForm.description" type="textarea" :rows="3" placeholder="现场发现的情况" />
        </el-form-item>
        <el-form-item label="处置建议">
          <el-input v-model="reportForm.suggestion" type="textarea" :rows="2" placeholder="可选" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="reportVisible = false">取消</el-button>
        <el-button type="primary" :loading="reportSaving" @click="submitReport">登记</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
/* 消缺时限：超期红色、临期琥珀 */
.sla { font-size: 12px; color: var(--text-muted); font-variant-numeric: tabular-nums; }
.sla--soon { color: var(--warning); font-weight: 600; }
.sla--over { color: var(--danger); font-weight: 600; }
.panel__pad { padding: 16px 20px; border-bottom: 1px solid var(--border-soft); }
.pager { padding: 14px 20px; display: flex; justify-content: flex-end; }
.drawer-footer { display: flex; align-items: center; gap: 10px; }
.similar-head { display: flex; align-items: baseline; gap: 10px; margin: 18px 0 10px; }
.similar-title { font-size: 13px; font-weight: 600; color: var(--text); }
.similar-list { display: flex; flex-direction: column; gap: 10px; }
.similar-item { padding: 10px 12px; border: 1px solid var(--border-soft); border-radius: 8px; }
.similar-item__top { display: flex; align-items: center; gap: 10px; margin-bottom: 4px; }
.similar-score { font-size: 11px; color: var(--el-color-primary); }
.similar-hours { font-size: 11px; color: var(--el-color-success); }
.similar-desc { font-size: 13px; color: var(--text); }
.similar-sug { font-size: 12px; color: var(--text-muted); margin-top: 3px; }
.similar-meta { font-size: 11.5px; color: var(--text-muted); margin-top: 4px; }
.drawer-footer__label { font-size: 12px; color: var(--text-muted); flex: 0 0 auto; }
</style>