<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { agentApi, dashboardApi, diagnosticsApi, type DiagnosticsItem } from '../api'
import PageHeader from '../components/PageHeader.vue'
import StatCard from '../components/StatCard.vue'
import { exportCsv } from '../utils/export'
import { loadJSON, saveJSON } from '../utils/storage'

const COMPARE_KEY = 'pi-compare-runs'

const loading = ref(false)
const probing = ref(false)
const probe = ref(false)
const items = ref<DiagnosticsItem[]>([])
const summary = ref<Record<string, number>>({})
const trial = ref<Record<string, any>>({})

interface CompareRun {
  id: number
  scene: string
  manualMinutes: number
  agentMinutes: number
  manualDefects: number
  agentDefects: number
  note: string
  recordedAt: string
}

const runs = ref<CompareRun[]>(loadJSON<CompareRun[]>(COMPARE_KEY, []))
const form = ref({ scene: '图书馆地下一层配电房（10 台设备）全流程巡检', manualMinutes: 0, agentMinutes: 0, manualDefects: 0, agentDefects: 0, note: '' })

const STATUS_TEXT: Record<string, string> = { ok: '已验证', enabled: '已启用', off: '未启用', fail: '验证失败' }
const GROUP_ORDER = ['华为能力', 'AI 能力', '自主性', '工程']

const groups = computed(() => {
  const map = new Map<string, DiagnosticsItem[]>()
  for (const it of items.value) {
    if (!map.has(it.group)) map.set(it.group, [])
    map.get(it.group)!.push(it)
  }
  return GROUP_ORDER.filter(g => map.has(g)).map(name => ({ name, items: map.get(name)! }))
})

const enabledIn = (g: { items: DiagnosticsItem[] }) =>
  g.items.filter(i => i.status === 'ok' || i.status === 'enabled').length

type Tone = 'success' | 'warning' | 'danger'
const healthTone = (rate: number): Tone => (rate >= 80 ? 'success' : rate >= 50 ? 'warning' : 'danger')

async function runDiag() {
  loading.value = true
  try {
    const res = await diagnosticsApi.run(probe.value)
    items.value = res.items || []
    summary.value = res.summary || {}
    ElMessage.success(`自检完成：已验证/已启用 ${(summary.value.ok || 0) + (summary.value.enabled || 0)} / ${summary.value.total || 0} 项`)
  } finally {
    loading.value = false
  }
}

async function loadTrial() {
  try {
    trial.value = await dashboardApi.trial()
  } catch {
    // 试点统计失败不影响能力矩阵展示
  }
}

/** 一键触发 Agent 全站巡检并计时，作为对比实验的 Agent 侧数据。 */
async function runAgentTimed() {
  probing.value = true
  const t0 = performance.now()
  try {
    const res = await agentApi.chat({ message: '巡检全部设备' })
    const ms = res.runMs ?? Math.round(performance.now() - t0)
    form.value.agentMinutes = Math.round((ms / 60000) * 100) / 100
    form.value.agentDefects = (res.answer?.match(/缺陷/g) ? 1 : 0)
    ElMessage.success(`Agent 全站巡检完成，用时 ${form.value.agentMinutes} 分钟`)
    loadTrial()
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  } finally {
    probing.value = false
  }
}

function addRun() {
  if (!form.value.manualMinutes || !form.value.agentMinutes) {
    ElMessage.warning('请填写人工与 Agent 的耗时（分钟）')
    return
  }
  runs.value.unshift({
    id: Date.now(),
    scene: form.value.scene,
    manualMinutes: form.value.manualMinutes,
    agentMinutes: form.value.agentMinutes,
    manualDefects: form.value.manualDefects,
    agentDefects: form.value.agentDefects,
    note: form.value.note,
    recordedAt: new Date().toLocaleString()
  })
  saveJSON(COMPARE_KEY, runs.value)
  ElMessage.success('已记录一次对比实验')
}

async function removeRun(row: CompareRun) {
  try {
    await ElMessageBox.confirm('确认删除该条实验记录？', '删除确认', { type: 'warning' })
  } catch {
    return
  }
  runs.value = runs.value.filter(r => r.id !== row.id)
  saveJSON(COMPARE_KEY, runs.value)
}

function exportCompare() {
  if (!runs.value.length) {
    ElMessage.warning('暂无可导出的对比实验记录')
    return
  }
  exportCsv('人工vsAgent巡检对比', [
    { key: 'scene', label: '场景' },
    { key: 'manualMinutes', label: '人工耗时(分钟)' },
    { key: 'agentMinutes', label: 'Agent耗时(分钟)' },
    { key: 'speedup', label: '效率提升(%)' },
    { key: 'manualDefects', label: '人工发现缺陷' },
    { key: 'agentDefects', label: 'Agent发现缺陷' },
    { key: 'note', label: '备注' },
    { key: 'recordedAt', label: '记录时间' }
  ], runs.value.map(r => ({
    ...r,
    speedup: r.manualMinutes ? Math.round((1 - r.agentMinutes / r.manualMinutes) * 100) : 0
  })))
  ElMessage.success('已导出对比实验数据')
}

/** 一键导出《试点运行报告》：能力矩阵 + 试点统计 + 对比实验。 */
function exportReport() {
  exportCsv('试点运行报告-能力矩阵', [
    { key: 'group', label: '分组' },
    { key: 'name', label: '能力项' },
    { key: 'statusText', label: '状态' },
    { key: 'detail', label: '说明' },
    { key: 'hint', label: '启用方式' }
  ], items.value.map(i => ({ ...i, statusText: STATUS_TEXT[i.status] || i.status })))

  exportCsv('试点运行报告-运行成效', [
    { key: 'metric', label: '指标' },
    { key: 'value', label: '数值' }
  ], [
    { metric: '巡检任务总数', value: trial.value.taskTotal ?? 0 },
    { metric: '其中 AI 归档任务', value: trial.value.aiTasks ?? 0 },
    { metric: 'AI 巡检占比(%)', value: trial.value.aiTaskRate ?? 0 },
    { metric: '缺陷总数', value: trial.value.defectTotal ?? 0 },
    { metric: '其中 AI 识别缺陷', value: trial.value.aiDefects ?? 0 },
    { metric: 'AI 缺陷识别占比(%)', value: trial.value.aiDefectRate ?? 0 },
    { metric: '工单总数', value: trial.value.orderTotal ?? 0 },
    { metric: '工单闭环率(%)', value: trial.value.orderCloseRate ?? 0 },
    { metric: '平均处置时长(小时)', value: trial.value.avgHandleHours ?? 0 },
    { metric: '近 7 天 AI 巡检', value: trial.value.aiTasksLast7d ?? 0 },
    { metric: '近 7 天新增缺陷', value: trial.value.defectsLast7d ?? 0 },
    { metric: '设备总数', value: trial.value.deviceTotal ?? 0 }
  ])
  ElMessage.success('已导出《试点运行报告》（能力矩阵 + 运行成效）')
}

onMounted(async () => {
  await Promise.all([runDiag(), loadTrial()])
})
</script>

<template>
  <div class="page" v-loading="loading">
    <PageHeader title="系统诊断" desc="一键核验各项能力启用状态与试点运行成效，可作为答辩现场验证入口">
      <el-switch v-model="probe" inline-prompt active-text="真实探测" inactive-text="只读检查" />
      <el-button @click="exportReport">导出试点报告</el-button>
      <el-button type="primary" @click="runDiag">运行自检</el-button>
    </PageHeader>

    <!-- 能力矩阵 -->
    <section v-for="g in groups" :key="g.name" class="panel">
      <div class="panel__head">
        <div class="panel__title">{{ g.name }}</div>
        <span class="text-subtle" style="font-size:12px">
          已启用 {{ enabledIn(g) }} / {{ g.items.length }}
        </span>
      </div>
      <div class="cap-grid">
        <div v-for="it in g.items" :key="it.key" class="cap-card" :class="`is-${it.status}`">
          <div class="cap-card__head">
            <span class="cap-name">{{ it.name }}</span>
            <span class="cap-badge">{{ STATUS_TEXT[it.status] }}</span>
          </div>
          <div class="cap-detail">{{ it.detail }}</div>
          <div v-if="it.hint" class="cap-hint">启用方式：{{ it.hint }}</div>
        </div>
      </div>
    </section>

    <!-- 试点运行成效 -->
    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">试点运行成效</div>
        <span class="text-subtle" style="font-size:12px">统计时点 {{ trial.generatedAt || '—' }}</span>
      </div>
      <div class="stat-grid">
        <StatCard label="巡检任务总数" :value="trial.taskTotal ?? 0" unit="条" />
        <StatCard label="AI 归档巡检" :value="trial.aiTasks ?? 0" unit="条" tone="success" />
        <StatCard label="AI 巡检占比" :value="trial.aiTaskRate ?? 0" unit="%" :tone="healthTone(trial.aiTaskRate ?? 0)" />
        <StatCard label="缺陷总数" :value="trial.defectTotal ?? 0" unit="项" />
        <StatCard label="AI 识别缺陷占比" :value="trial.aiDefectRate ?? 0" unit="%" :tone="healthTone(trial.aiDefectRate ?? 0)" />
        <StatCard label="工单闭环率" :value="trial.orderCloseRate ?? 0" unit="%" :tone="healthTone(trial.orderCloseRate ?? 0)" />
      </div>
      <div class="trial-extra">
        <span>平均处置时长 <b class="tnum">{{ trial.avgHandleHours ?? 0 }}</b> 小时（样本 {{ trial.handleSamples ?? 0 }}）</span>
        <span>近 7 天：AI 巡检 <b class="tnum">{{ trial.aiTasksLast7d ?? 0 }}</b> 次 / 新增缺陷 <b class="tnum">{{ trial.defectsLast7d ?? 0 }}</b> 项</span>
        <span>设备总数 <b class="tnum">{{ trial.deviceTotal ?? 0 }}</b> 台</span>
      </div>
    </section>

    <!-- 对比实验 -->
    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">人工 vs Agent 巡检对比实验</div>
        <span class="text-subtle" style="font-size:12px">用于产出答辩引用的实测对比数据</span>
      </div>

      <div class="compare-form">
        <el-input v-model="form.scene" placeholder="实验场景" style="width:280px" />
        <el-input-number v-model="form.manualMinutes" :min="0" :precision="1" :step="1" placeholder="人工耗时" />
        <span class="text-subtle">分钟（人工）</span>
        <el-input-number v-model="form.agentMinutes" :min="0" :precision="2" :step="0.1" placeholder="Agent 耗时" />
        <span class="text-subtle">分钟（Agent）</span>
        <el-input-number v-model="form.manualDefects" :min="0" placeholder="人工发现缺陷" />
        <el-button :loading="probing" @click="runAgentTimed">一键跑 Agent 巡检计时</el-button>
        <el-button type="primary" @click="addRun">记录</el-button>
        <el-button @click="exportCompare">导出对比数据</el-button>
      </div>

      <el-table :data="runs" stripe size="small" style="margin-top:12px">
        <el-table-column prop="scene" label="场景" min-width="200" show-overflow-tooltip />
        <el-table-column prop="manualMinutes" label="人工(分钟)" width="110" />
        <el-table-column prop="agentMinutes" label="Agent(分钟)" width="110" />
        <el-table-column label="效率提升" width="110">
          <template #default="{ row }">
            <el-tag type="success" effect="plain">
              {{ row.manualMinutes ? Math.round((1 - row.agentMinutes / row.manualMinutes) * 100) : 0 }}%
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="recordedAt" label="记录时间" width="170" />
        <el-table-column prop="note" label="备注" min-width="120" show-overflow-tooltip />
        <el-table-column label="操作" width="80">
          <template #default="{ row }">
            <el-button link type="danger" @click="removeRun(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="empty-note">暂无实验记录。填写人工耗时后，可点「一键跑 Agent 巡检计时」自动采集 Agent 侧数据。</div>
        </template>
      </el-table>
    </section>
  </div>
</template>

<style scoped>
.cap-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.cap-card {
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 12px 14px;
  background: var(--bg-subtle);
}
.cap-card.is-ok { border-color: var(--success-border); background: var(--success-bg); }
.cap-card.is-fail { border-color: var(--danger-border); background: var(--danger-bg); }
.cap-card.is-off { background: var(--bg-muted); }
.cap-card__head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.cap-name { font-size: 13px; font-weight: 600; color: var(--text-strong); }
.cap-badge {
  font-size: 11px; padding: 1px 7px; border-radius: var(--radius-xs);
  border: 1px solid var(--border-strong); color: var(--text-muted); background: var(--bg-surface);
}
.cap-card.is-ok .cap-badge { color: var(--success); border-color: var(--success-border); background: #fff; }
.cap-card.is-fail .cap-badge { color: var(--danger); border-color: var(--danger-border); background: #fff; }
.cap-detail { font-size: 12px; color: var(--text-muted); margin-top: 6px; line-height: 1.6; }
.cap-hint { font-size: 11px; color: var(--text-subtle); margin-top: 4px; }

.trial-extra {
  display: flex; flex-wrap: wrap; gap: 24px;
  margin-top: 14px; padding-top: 12px;
  border-top: 1px solid var(--border-soft);
  font-size: 12px; color: var(--text-muted);
}
.trial-extra b { color: var(--text-strong); }

.compare-form { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.compare-form .el-input-number { width: 130px; }

@media (max-width: 1100px) { .cap-grid { grid-template-columns: 1fr; } }
</style>