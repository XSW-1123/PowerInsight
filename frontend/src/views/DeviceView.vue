<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { deviceApi } from '../api'
import PageHeader from '../components/PageHeader.vue'
import { hasRole } from '../utils/auth'
import { exportCsv } from '../utils/export'
import { loadJSON, saveJSON } from '../utils/storage'
import {
  DEFECT_LEVEL_LABEL, DEFECT_TYPE_LABEL,
  DEVICE_STATUS_LABEL, DEVICE_TYPE_LABEL, ORDER_STATUS_LABEL,
  TASK_STATUS_LABEL, healthTagType, label
} from '../utils/options'

const QUERY_KEY = 'pi-device-query'

const list = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const drawer = ref(false)
const historyDrawer = ref(false)
const historyDevice = ref<any>(null)
const historyLoading = ref(false)
const history = reactive<{ defects: any[]; workOrders: any[]; inspections: any[] }>({ defects: [], workOrders: [], inspections: [] })
const formRef = ref<FormInstance>()

const query = reactive(Object.assign(
  { keyword: '', deviceType: '', roomCode: '', pageNum: 1, pageSize: 10 },
  loadJSON(QUERY_KEY, {})
))

const TYPE_OPTIONS = Object.entries(DEVICE_TYPE_LABEL)
const STATUS_OPTIONS = Object.entries(DEVICE_STATUS_LABEL)

const emptyForm = () => ({
  id: undefined as number | undefined,
  deviceCode: '', deviceName: '', deviceType: 'TRANSFORMER',
  location: '', roomCode: '', ratedParams: '', installDate: '',
  status: 'RUNNING', healthScore: 100, inspectCycleDays: 30, remark: ''
})
const form = reactive(emptyForm())

const rules: FormRules = {
  deviceCode: [{ required: true, message: '请输入设备编号', trigger: 'blur' }],
  deviceName: [{ required: true, message: '请输入设备名称', trigger: 'blur' }],
  deviceType: [{ required: true, message: '请选择设备类型', trigger: 'change' }]
}

const hasFilter = computed(() => !!(query.keyword || query.deviceType || query.roomCode))

const importing = ref(false)
const csvInput = ref<HTMLInputElement>()

function triggerImport() {
  csvInput.value?.click()
}

/** 导入真实设备台账（CSV）：编号存在则更新，否则新增。仅管理员可见入口。 */
async function onCsvChange(ev: Event) {
  const el = ev.target as HTMLInputElement
  const file = el.files?.[0]
  el.value = ''
  if (!file) return
  importing.value = true
  try {
    const text = await file.text()
    const res = await deviceApi.importCsv(text)
    ElMessage.success(`导入完成：新增 ${res.created}，更新 ${res.updated}，失败 ${res.failed}`)
    if (res.errors?.length) {
      await ElMessageBox.alert(res.errors.slice(0, 10).join('\n'), '部分行导入失败', { type: 'warning' })
    }
    query.pageNum = 1
    load()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  } finally {
    importing.value = false
  }
}

function persistQuery() {
  saveJSON(QUERY_KEY, { keyword: query.keyword, deviceType: query.deviceType, roomCode: query.roomCode, pageSize: query.pageSize })
}

async function load() {
  loading.value = true
  try {
    const data = await deviceApi.page(query)
    list.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function search() {
  query.pageNum = 1
  persistQuery()
  load()
}

function resetQuery() {
  query.keyword = ''
  query.deviceType = ''
  query.roomCode = ''
  query.pageNum = 1
  persistQuery()
  load()
}

function exportList() {
  if (!list.value.length) {
    ElMessage.warning('当前没有可导出的数据')
    return
  }
  exportCsv('设备台账', [
    { key: 'deviceCode', label: '设备编号' },
    { key: 'deviceName', label: '设备名称' },
    { key: 'deviceTypeLabel', label: '设备类型' },
    { key: 'location', label: '安装位置' },
    { key: 'roomCode', label: '配电房' },
    { key: 'ratedParams', label: '额定参数' },
    { key: 'healthScore', label: '健康度' },
    { key: 'statusLabel', label: '运行状态' },
    { key: 'nextInspectDate', label: '下次巡检' }
  ], list.value.map(d => ({
    ...d,
    deviceTypeLabel: label(DEVICE_TYPE_LABEL, d.deviceType),
    statusLabel: label(DEVICE_STATUS_LABEL, d.status)
  })))
  ElMessage.success('已导出当前页数据')
}

function openCreate() {
  Object.assign(form, emptyForm())
  drawer.value = true
}

function openEdit(row: any) {
  const base = emptyForm()
  Object.assign(form, base)
  for (const key of Object.keys(base)) {
    if (row[key] !== undefined && row[key] !== null) (form as any)[key] = row[key]
  }
  drawer.value = true
}

async function submit() {
  if (!formRef.value) return
  await formRef.value.validate(async (ok) => {
    if (!ok) return
    saving.value = true
    try {
      const payload: Record<string, any> = {
        deviceCode: form.deviceCode,
        deviceName: form.deviceName,
        deviceType: form.deviceType,
        location: form.location || null,
        roomCode: form.roomCode || null,
        ratedParams: form.ratedParams || null,
        installDate: form.installDate || null,
        status: form.status,
        healthScore: form.healthScore,
        inspectCycleDays: form.inspectCycleDays,
        remark: form.remark || null
      }
      if (form.id) {
        payload.id = form.id
        await deviceApi.update(payload)
        ElMessage.success('设备已更新')
      } else {
        await deviceApi.create(payload)
        ElMessage.success('设备已新增')
      }
      drawer.value = false
      load()
    } catch (e: any) {
      if (e?.message) ElMessage.error(e.message)
    } finally {
      saving.value = false
    }
  })
}

async function remove(row: any) {
  try {
    await ElMessageBox.confirm(`确认删除设备「${row.deviceName}」？删除后不可恢复。`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deviceApi.remove(row.id)
    ElMessage.success('已删除')
    load()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  }
}

/** 设备履历：后端单次聚合返回该设备的缺陷、工单、巡检记录。 */
async function openHistory(row: any) {
  historyDevice.value = row
  historyDrawer.value = true
  historyLoading.value = true
  history.defects = []
  history.workOrders = []
  history.inspections = []
  try {
    const data = await deviceApi.profile(row.id)
    history.defects = data?.defects || []
    history.workOrders = data?.workOrders || []
    history.inspections = data?.inspections || []
  } catch {
    // 履历拉取失败不阻塞展示
  } finally {
    historyLoading.value = false
  }
}

onMounted(() => {
  // 恢复的筛选条件同步到请求对象（pageNum 始终从第一页开始）
  query.pageNum = 1
  load()
})
</script>

<template>
  <div class="page">
    <PageHeader title="设备台账" desc="配电房设备资产、运行状态与巡检周期的统一维护">
      <el-button v-if="hasRole('ADMIN')" :loading="importing" @click="triggerImport">导入台账</el-button>
      <input ref="csvInput" type="file" accept=".csv,text/csv" hidden @change="onCsvChange" />
      <el-button @click="exportList">导出</el-button>
      <el-button v-if="hasRole('ADMIN')" type="primary" @click="openCreate">新增设备</el-button>
    </PageHeader>

    <section class="panel panel--flush">
      <div class="toolbar panel__pad">
        <div class="toolbar__filters">
          <el-input v-model="query.keyword" placeholder="设备名称 / 编号" clearable style="width:200px"
                    @keyup.enter="search" />
          <el-select v-model="query.deviceType" placeholder="设备类型" clearable style="width:140px" @change="search">
            <el-option v-for="[k, v] in TYPE_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
          <el-input v-model="query.roomCode" placeholder="配电房编号" clearable style="width:140px"
                    @keyup.enter="search" />
          <el-button type="primary" @click="search">查询</el-button>
          <el-button @click="resetQuery">重置</el-button>
        </div>
        <span class="text-subtle" style="font-size:12px">共 {{ total }} 台设备</span>
      </div>

      <el-table :data="list" v-loading="loading" stripe>
        <el-table-column prop="deviceCode" label="设备编号" width="140" />
        <el-table-column prop="deviceName" label="设备名称" min-width="150" />
        <el-table-column label="类型" width="100">
          <template #default="{ row }">{{ label(DEVICE_TYPE_LABEL, row.deviceType) }}</template>
        </el-table-column>
        <el-table-column prop="location" label="安装位置" min-width="160" show-overflow-tooltip />
        <el-table-column prop="ratedParams" label="额定参数" min-width="170" show-overflow-tooltip />
        <el-table-column label="健康度" width="100" align="center">
          <template #default="{ row }">
            <span class="score" :class="`tone-${healthTagType(row.healthScore)}`">{{ row.healthScore }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="nextInspectDate" label="下次巡检" width="120" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-dot" :class="row.status === 'RUNNING' ? 'is-success' : row.status === 'MAINTENANCE' ? 'is-warning' : ''">
              {{ label(DEVICE_STATUS_LABEL, row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" :width="hasRole('ADMIN') ? 180 : 80" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openHistory(row)">履历</el-button>
            <el-button v-if="hasRole('ADMIN')" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button v-if="hasRole('ADMIN')" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="empty-note">
            {{ hasFilter ? '未找到符合条件的设备' : '暂无设备数据' }}
            <div style="margin-top:10px">
              <el-button v-if="hasFilter" size="small" @click="resetQuery">清除筛选条件</el-button>
              <el-button v-else-if="hasRole('ADMIN')" size="small" type="primary" @click="openCreate">新增设备</el-button>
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

    <el-drawer v-model="drawer" :title="form.id ? '编辑设备' : '新增设备'" size="460px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px">
        <el-form-item label="设备编号" prop="deviceCode">
          <el-input v-model="form.deviceCode" placeholder="如 TR-01-001" />
        </el-form-item>
        <el-form-item label="设备名称" prop="deviceName">
          <el-input v-model="form.deviceName" placeholder="如 1号干式变压器" />
        </el-form-item>
        <el-form-item label="设备类型" prop="deviceType">
          <el-select v-model="form.deviceType" style="width:100%">
            <el-option v-for="[k, v] in TYPE_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="安装位置">
          <el-input v-model="form.location" />
        </el-form-item>
        <el-form-item label="配电房编号">
          <el-input v-model="form.roomCode" placeholder="如 PD-01" />
        </el-form-item>
        <el-form-item label="额定参数">
          <el-input v-model="form.ratedParams" />
        </el-form-item>
        <el-form-item label="投运日期">
          <el-date-picker v-model="form.installDate" type="date" value-format="YYYY-MM-DD" style="width:100%" />
        </el-form-item>
        <el-form-item label="运行状态">
          <el-select v-model="form.status" style="width:100%">
            <el-option v-for="[k, v] in STATUS_OPTIONS" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item label="健康度">
          <el-input-number v-model="form.healthScore" :min="0" :max="100" style="width:100%" />
        </el-form-item>
        <el-form-item label="巡检周期">
          <el-input-number v-model="form.inspectCycleDays" :min="1" :max="365" style="width:100%" />
          <span class="text-subtle" style="margin-left:8px;font-size:12px">天</span>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="drawer = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-drawer>

    <el-drawer v-model="historyDrawer" title="设备履历" size="520px">
      <div v-if="historyDevice" v-loading="historyLoading">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="设备">{{ historyDevice.deviceName }}</el-descriptions-item>
          <el-descriptions-item label="编号">{{ historyDevice.deviceCode }}</el-descriptions-item>
          <el-descriptions-item label="类型">{{ label(DEVICE_TYPE_LABEL, historyDevice.deviceType) }}</el-descriptions-item>
          <el-descriptions-item label="健康度">{{ historyDevice.healthScore }}</el-descriptions-item>
        </el-descriptions>

        <el-tabs style="margin-top:16px">
          <el-tab-pane :label="`缺陷 ${history.defects.length}`">
            <div v-if="!history.defects.length" class="empty-note">该设备暂无缺陷记录</div>
            <div v-for="d in history.defects" :key="d.id" class="his-row">
              <div class="his-row__main">
                <span class="his-no">{{ d?.defectNo }}</span>
                <el-tag size="small" :type="d?.defectLevel === 'SERIOUS' || d?.defectLevel === 'CRITICAL' ? 'warning' : 'info'" effect="plain">
                  {{ label(DEFECT_TYPE_LABEL, d?.defectType) }} · {{ label(DEFECT_LEVEL_LABEL, d?.defectLevel) }}
                </el-tag>
                <span class="text-subtle" style="margin-left:auto;font-size:12px">{{ d?.createTime }}</span>
              </div>
              <div class="his-row__desc">{{ d?.description }}</div>
            </div>
          </el-tab-pane>
          <el-tab-pane :label="`工单 ${history.workOrders.length}`">
            <div v-if="!history.workOrders.length" class="empty-note">该设备暂无工单记录</div>
            <div v-for="o in history.workOrders" :key="o.id" class="his-row">
              <div class="his-row__main">
                <span class="his-no">{{ o?.orderNo }}</span>
                <el-tag size="small" effect="plain">{{ label(ORDER_STATUS_LABEL, o?.status) }}</el-tag>
                <span class="text-subtle" style="margin-left:auto;font-size:12px">
                  {{ o?.assignee || '—' }} · {{ o?.createTime }}
                </span>
              </div>
              <div class="his-row__desc">{{ o?.title }}</div>
            </div>
          </el-tab-pane>
          <el-tab-pane :label="`巡检 ${history.inspections.length}`">
            <div v-if="!history.inspections.length" class="empty-note">该设备暂无巡检记录</div>
            <div v-for="t in history.inspections" :key="t.id" class="his-row">
              <div class="his-row__main">
                <span class="his-no">{{ t?.taskNo }}</span>
                <el-tag size="small" effect="plain">{{ label(TASK_STATUS_LABEL, t?.status) }}</el-tag>
                <span class="text-subtle" style="margin-left:auto;font-size:12px">{{ t?.planDate || t?.createTime }}</span>
              </div>
              <div class="his-row__desc">{{ t?.remark || '—' }}</div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.panel__pad { padding: 16px 20px; border-bottom: 1px solid var(--border-soft); }
.pager { padding: 14px 20px; display: flex; justify-content: flex-end; }
.his-row { padding: 10px 0; border-bottom: 1px solid var(--border-soft); }
.his-row__main { display: flex; align-items: center; gap: 8px; }
.his-no { font-size: 13px; font-weight: 600; color: var(--text-strong); }
.his-row__desc { font-size: 12px; color: var(--text-muted); margin-top: 4px; }
.score { font-weight: 600; }
.score.tone-success { color: var(--success); }
.score.tone-primary { color: var(--primary-600); }
.score.tone-warning { color: var(--warning); }
.score.tone-danger { color: var(--danger); }
.score.tone-info { color: var(--text-muted); }
</style>