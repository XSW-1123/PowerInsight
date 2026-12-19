<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { deviceApi, inspectionApi, uploadPhoto, type InspectionCheckResult } from '../api'
import PageHeader from '../components/PageHeader.vue'
import { exportCsv } from '../utils/export'
import { loadJSON, saveJSON } from '../utils/storage'
import { TASK_STATUS_LABEL, label } from '../utils/options'

const list = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const dispatching = ref(false)
const deviceNames = ref<Record<number, string>>({})
const detail = ref<any>(null)

const QUERY_KEY = 'pi-inspection-query'
const query = reactive(Object.assign(
  { status: '', assignee: '', pageNum: 1, pageSize: 10 },
  loadJSON(QUERY_KEY, {})
))
const STATUS_OPTIONS = Object.entries(TASK_STATUS_LABEL)

function deviceName(id: number) {
  return deviceNames.value[id] || `设备#${id}`
}

function parseList(s?: string): string[] {
  if (!s) return []
  try {
    const v = JSON.parse(s)
    return Array.isArray(v) ? v : []
  } catch {
    return []
  }
}

function dotTone(status: string) {
  return status === 'FINISHED' ? 'is-success' : status === 'RUNNING' ? 'is-primary' : status === 'OVERDUE' ? 'is-danger' : ''
}

async function load() {
  loading.value = true
  try {
    const data = await inspectionApi.page(query)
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
    // 设备名映射失败不影响列表展示
  }
}

function persistQuery() {
  saveJSON(QUERY_KEY, { status: query.status, assignee: query.assignee, pageSize: query.pageSize })
}

function search() {
  query.pageNum = 1
  persistQuery()
  load()
}

function exportList() {
  if (!list.value.length) {
    ElMessage.warning('当前没有可导出的数据')
    return
  }
  exportCsv('巡检任务', [
    { key: 'taskNo', label: '任务编号' },
    { key: 'deviceName', label: '设备' },
    { key: 'planDate', label: '计划日期' },
    { key: 'assignee', label: '执行人' },
    { key: 'statusLabel', label: '状态' },
    { key: 'startTime', label: '开始时间' },
    { key: 'endTime', label: '完成时间' },
    { key: 'remark', label: '备注' }
  ], list.value.map(t => ({
    ...t, deviceName: deviceName(t.deviceId), statusLabel: label(TASK_STATUS_LABEL, t.status)
  })))
  ElMessage.success('已导出当前页数据')
}

async function autoDispatch() {
  dispatching.value = true
  try {
    const data = await inspectionApi.autoDispatch()
    ElMessage.success(data.message || '已自动派发巡检任务')
    search()
  } finally {
    dispatching.value = false
  }
}

async function start(row: any) {
  try {
    await inspectionApi.start(row.id)
    ElMessage.success('已实名打卡开始执行')
    load()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  }
}

// ---------------- 结构化巡检：逐项结果 + 实测值 + 现场证据 + 异常闭环 ----------------
const finishVisible = ref(false)
const finishing = ref(false)
const uploading = ref(false)
const finishTask = ref<any>(null)
const finishForm = reactive({
  photos: [] as string[],
  remark: '设备运行正常，现场无遗留物',
  checkResults: [] as InspectionCheckResult[],
  defectType: 'READING_ANOMALY',
  defectLevel: 'GENERAL',
  defectDescription: '',
  defectSuggestion: ''
})
const hasAbnormal = computed(() => finishForm.checkResults.some(r => r.status === 'ABNORMAL'))

function isMeasurement(item: string) {
  return /温|读数|电流|电压/.test(item)
}

function defaultUnit(item: string) {
  if (item.includes('温')) return '℃'
  if (item.includes('电流')) return 'A'
  if (item.includes('电压')) return 'V'
  return ''
}

function openFinish(row: any) {
  finishTask.value = row
  finishForm.photos = []
  finishForm.remark = '设备运行正常，现场无遗留物'
  finishForm.checkResults = parseList(row.checklist).map(item => ({
    item, status: 'NORMAL', value: '', unit: defaultUnit(item)
  }))
  finishForm.defectDescription = ''
  finishForm.defectSuggestion = ''
  finishVisible.value = true
}

async function uploadFiles(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || []).slice(0, 4)
  if (!files.length) return
  uploading.value = true
  try {
    for (const file of files) {
      const result = await uploadPhoto(file)
      finishForm.photos.push(result.url)
    }
    ElMessage.success(`已上传 ${files.length} 张现场照片`)
  } catch (e: any) {
    ElMessage.error(e?.message || '照片上传失败')
  } finally {
    uploading.value = false
    input.value = ''
  }
}

async function submitFinish() {
  if (!finishTask.value) return
  if (!finishForm.photos.length) {
    ElMessage.warning('请至少上传一张现场照片')
    return
  }
  const missing = finishForm.checkResults.find(r => isMeasurement(r.item) && (!r.value?.trim() || !r.unit?.trim()))
  if (missing) {
    ElMessage.warning(`请填写「${missing.item}」的实测值与单位`)
    return
  }
  if (hasAbnormal.value && !finishForm.defectDescription.trim()) {
    ElMessage.warning('存在异常项，请填写缺陷描述并同步建档')
    return
  }
  finishing.value = true
  try {
    const result = await inspectionApi.finish(finishTask.value.id, {
      photos: finishForm.photos,
      remark: finishForm.remark,
      checkResults: finishForm.checkResults,
      ...(hasAbnormal.value ? {
        defectType: finishForm.defectType,
        defectLevel: finishForm.defectLevel,
        defectDescription: finishForm.defectDescription,
        defectSuggestion: finishForm.defectSuggestion
      } : {})
    })
    ElMessage.success(result.defectNo ? `巡检完成，已关联缺陷 ${result.defectNo}` : '结构化巡检记录已归档')
    finishVisible.value = false
    load()
  } catch (e: any) {
    ElMessage.error(e?.message || '巡检提交失败')
  } finally {
    finishing.value = false
  }
}

function parseResults(json?: string): InspectionCheckResult[] {
  try {
    const value = json ? JSON.parse(json) : []
    return Array.isArray(value) ? value : []
  } catch { return [] }
}

onMounted(async () => {
  await Promise.all([load(), loadDeviceNames()])
})
</script>

<template>
  <div class="page">
    <PageHeader title="巡检任务" desc="实名打卡、逐项实测、现场取证与异常缺陷强制闭环">
      <el-button @click="exportList">导出</el-button>
      <el-button type="primary" :loading="dispatching" @click="autoDispatch">生成巡检计划</el-button>
    </PageHeader>

    <section class="panel panel--flush">
      <div class="toolbar panel__pad">
        <div class="toolbar__filters">
          <el-select v-model="query.status" placeholder="任务状态" clearable style="width:140px" @change="search">
            <el-option v-for="[k, v] in STATUS_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
          <el-input v-model="query.assignee" placeholder="执行人" clearable style="width:140px" @keyup.enter="search" />
          <el-button type="primary" @click="search">查询</el-button>
        </div>
        <span class="text-subtle" style="font-size:12px">共 {{ total }} 条任务</span>
      </div>

      <el-table :data="list" v-loading="loading" stripe>
        <el-table-column prop="taskNo" label="任务编号" width="180" />
        <el-table-column label="设备" min-width="150">
          <template #default="{ row }">{{ deviceName(row.deviceId) }}</template>
        </el-table-column>
        <el-table-column prop="planDate" label="计划日期" width="120" />
        <el-table-column prop="assignee" label="执行人" width="100" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <span class="status-dot" :class="dotTone(row.status)">{{ label(TASK_STATUS_LABEL, row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="startTime" label="开始时间" width="170" />
        <el-table-column prop="endTime" label="完成时间" width="170" />
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="detail = row">详情</el-button>
            <el-button link v-if="row.status === 'PENDING' || row.status === 'OVERDUE'" type="primary" @click="start(row)">现场打卡</el-button>
            <el-button link v-if="row.status === 'RUNNING'" type="success" @click="openFinish(row)">录入巡检</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="empty-note">暂无巡检任务，可点击右上角「生成巡检计划」按周期自动派发</div>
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

    <el-drawer :model-value="!!detail" title="巡检任务详情" size="420px" @update:model-value="detail = null">
      <el-descriptions v-if="detail" :column="1" border>
        <el-descriptions-item label="任务编号">{{ detail.taskNo }}</el-descriptions-item>
        <el-descriptions-item label="设备">{{ deviceName(detail.deviceId) }}</el-descriptions-item>
        <el-descriptions-item label="计划日期">{{ detail.planDate }}</el-descriptions-item>
        <el-descriptions-item label="执行人">{{ detail.assignee || '—' }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ label(TASK_STATUS_LABEL, detail.status) }}</el-descriptions-item>
        <el-descriptions-item label="开始时间">{{ detail.startTime || '—' }}</el-descriptions-item>
        <el-descriptions-item label="完成时间">{{ detail.endTime || '—' }}</el-descriptions-item>
        <el-descriptions-item label="巡检项">
          <template v-if="parseList(detail.checklist).length">
            <el-tag v-for="c in parseList(detail.checklist)" :key="c" size="small" type="info" effect="plain"
                    style="margin:0 6px 6px 0">{{ c }}</el-tag>
          </template>
          <span v-else class="text-subtle">—</span>
        </el-descriptions-item>
        <el-descriptions-item label="逐项结果">
          <div v-if="parseResults(detail.checkResults).length" class="result-list">
            <div v-for="r in parseResults(detail.checkResults)" :key="r.item" class="result-row">
              <span>{{ r.item }}</span>
              <b :class="{ 'is-abnormal': r.status === 'ABNORMAL' }">{{ r.status === 'ABNORMAL' ? '异常' : '正常' }}</b>
              <span>{{ r.value ? `${r.value} ${r.unit || ''}` : '—' }}</span>
            </div>
          </div>
          <span v-else class="text-subtle">历史任务未记录结构化实测值</span>
        </el-descriptions-item>
        <el-descriptions-item label="现场照片">
          <template v-if="parseList(detail.photos).length">
            <div style="display:flex;gap:8px;flex-wrap:wrap">
              <el-image v-for="p in parseList(detail.photos)" :key="p" :src="p"
                        :preview-src-list="parseList(detail.photos)" preview-teleported fit="cover"
                        style="width:96px;height:72px;border-radius:4px;border:1px solid var(--border)" />
            </div>
          </template>
          <span v-else class="text-subtle">暂无</span>
        </el-descriptions-item>
        <el-descriptions-item label="备注">{{ detail.remark || '—' }}</el-descriptions-item>
      </el-descriptions>
    </el-drawer>

    <el-dialog v-model="finishVisible" title="现场结构化巡检" width="720px" :close-on-click-modal="false">
      <template v-if="finishTask">
        <div class="finish-context">
          <span class="mono">{{ finishTask.taskNo }}</span>
          <span>{{ deviceName(finishTask.deviceId) }}</span>
          <span>所有项目均须逐项确认，异常项自动生成缺陷记录</span>
        </div>
        <div class="check-result-list">
          <div v-for="result in finishForm.checkResults" :key="result.item" class="check-result-row">
            <div class="check-result-name">{{ result.item }}</div>
            <el-radio-group v-model="result.status" size="small">
              <el-radio-button value="NORMAL">正常</el-radio-button>
              <el-radio-button value="ABNORMAL">异常</el-radio-button>
            </el-radio-group>
            <template v-if="isMeasurement(result.item)">
              <el-input v-model="result.value" placeholder="实测值" style="width:120px" />
              <el-input v-model="result.unit" placeholder="单位" style="width:70px" />
            </template>
            <span v-else class="text-subtle check-evidence">现场状态确认</span>
          </div>
        </div>

        <div v-if="hasAbnormal" class="defect-section">
          <div class="section-caption">异常闭环登记</div>
          <div class="defect-grid">
            <el-select v-model="finishForm.defectType" placeholder="缺陷类型">
              <el-option label="读数异常" value="READING_ANOMALY" />
              <el-option label="锈蚀" value="RUST" />
              <el-option label="渗漏" value="OIL_LEAK" />
              <el-option label="位置/机械异常" value="SWITCH_MISPLACE" />
            </el-select>
            <el-select v-model="finishForm.defectLevel" placeholder="缺陷等级">
              <el-option label="一般缺陷" value="GENERAL" />
              <el-option label="严重缺陷" value="SERIOUS" />
              <el-option label="危急缺陷" value="CRITICAL" />
            </el-select>
          </div>
          <el-input v-model="finishForm.defectDescription" type="textarea" :rows="2" placeholder="客观描述异常位置、实测值与现象（必填）" />
          <el-input v-model="finishForm.defectSuggestion" placeholder="处置建议（可选）" style="margin-top:8px" />
        </div>

        <el-form label-position="top" style="margin-top:16px">
          <el-form-item label="巡检结论">
            <el-input v-model="finishForm.remark" type="textarea" :rows="2" />
          </el-form-item>
          <el-form-item label="现场照片（至少 1 张，最多一次上传 4 张）" required>
            <label class="photo-upload" :class="{ 'is-uploading': uploading }">
              {{ uploading ? '正在上传…' : '选择并上传现场照片' }}
              <input type="file" accept="image/*" multiple :disabled="uploading" @change="uploadFiles" />
            </label>
            <div v-if="finishForm.photos.length" class="photo-list">
              <el-image v-for="photo in finishForm.photos" :key="photo" :src="photo" :preview-src-list="finishForm.photos"
                        preview-teleported fit="cover" class="photo-preview" />
            </div>
          </el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="finishVisible = false">取消</el-button>
        <el-button type="primary" :loading="finishing" @click="submitFinish">提交并归档</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.panel__pad { padding: 16px 20px; border-bottom: 1px solid var(--border-soft); }
.pager { padding: 14px 20px; display: flex; justify-content: flex-end; }
.finish-context { display:flex; gap:14px; align-items:center; flex-wrap:wrap; margin-bottom:16px; color:var(--text-subtle); font-size:12px; }
.check-result-list { display:flex; flex-direction:column; border:1px solid var(--border-soft); border-radius:8px; overflow:hidden; }
.check-result-row { display:flex; align-items:center; gap:10px; padding:11px 12px; border-bottom:1px solid var(--border-soft); }
.check-result-row:last-child { border-bottom:0; }
.check-result-name { flex:1; min-width:140px; color:var(--text); font-size:13px; }
.check-evidence { font-size:12px; width:190px; text-align:right; }
.defect-section { margin-top:14px; padding:14px; border-left:3px solid var(--el-color-danger); background:var(--el-color-danger-light-9); }
.section-caption { margin-bottom:10px; color:var(--el-color-danger); font-size:13px; font-weight:600; }
.defect-grid { display:grid; grid-template-columns:1fr 1fr; gap:10px; margin-bottom:10px; }
.photo-upload { display:inline-flex; align-items:center; justify-content:center; min-height:36px; padding:0 16px; border:1px dashed var(--el-color-primary); border-radius:6px; color:var(--el-color-primary); cursor:pointer; font-size:13px; }
.photo-upload input { display:none; }
.photo-upload.is-uploading { opacity:.6; cursor:wait; }
.photo-list { display:flex; flex-wrap:wrap; gap:8px; margin-top:10px; }
.photo-preview { width:104px; height:78px; border-radius:6px; border:1px solid var(--border-soft); }
.result-list { display:flex; flex-direction:column; gap:7px; }
.result-row { display:grid; grid-template-columns:1fr 42px 90px; gap:8px; font-size:12px; }
.result-row b { color:var(--el-color-success); }
.result-row b.is-abnormal { color:var(--el-color-danger); }
</style>