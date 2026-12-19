<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import { dashboardApi, defectApi, deviceApi, userApi } from '../api'
import PageHeader from '../components/PageHeader.vue'
import OneLineDiagram from '../components/OneLineDiagram.vue'
import StatCard from '../components/StatCard.vue'
import { CHART_COLORS, DEFECT_LEVEL_LABEL, DEFECT_TYPE_LABEL, DEVICE_TYPE_LABEL, label } from '../utils/options'
import { getAuth } from '../utils/auth'

const router = useRouter()
const auth = getAuth()
const ROLE_LABEL: Record<string, string> = { ADMIN: '系统管理员', INSPECTOR: '巡检员', REPAIRER: '维修员' }
const roleLabel = computed(() => ROLE_LABEL[auth?.role || ''] || auth?.role || '')
const pendingUserCount = ref(0)
const overview = ref<Record<string, any>>({})
const trend = ref<Array<{ date: string; count: number }>>([])
const diagramDevices = ref<any[]>([])
const openDefectMap = ref<Record<number, number>>({})
const prevTotal = ref(0)
const rangeDays = ref(7)

type RoleTask = { no: string; title: string; desc: string; path: string; tag: string; count?: number }
/** 首页先回答“我现在该做什么”，而不是一上来就堆图表。 */
const roleTasks = computed<RoleTask[]>(() => {
  const defects = Number(overview.value.defectOpen ?? 0)
  const orders = Number(overview.value.orderUnclosed ?? 0)
  const overdueOrders = Number(overview.value.orderOverdue ?? 0)
  const completion = Number(overview.value.inspectionCompletionRate ?? 0)
  if (auth?.role === 'ADMIN') {
    return [
      { no: '01', title: '实名准入审批', desc: `${pendingUserCount.value} 人待核验单位与工号`, path: '/admin/users', tag: '账号', count: pendingUserCount.value },
      { no: '02', title: '未闭环工单', desc: `${orders} 张待处置${overdueOrders ? ` · ${overdueOrders} 张超期` : ''}`, path: '/work-order', tag: '工单', count: orders },
      { no: '03', title: '待处理缺陷', desc: `${defects} 项缺陷未闭环`, path: '/defect', tag: '缺陷', count: defects },
      { no: '04', title: '审计与合规', desc: '登录、审批与写操作留痕', path: '/governance', tag: '审计' }
    ]
  }
  if (auth?.role === 'REPAIRER') {
    return [
      { no: '01', title: '待处置工单', desc: `${orders} 张待处理${overdueOrders ? ` · ${overdueOrders} 张超期` : ''}`, path: '/work-order', tag: '工单', count: orders },
      { no: '02', title: '两票作业', desc: '作业前核对许可、监护与五防', path: '/ticket', tag: '两票' },
      { no: '03', title: '设备台账', desc: '核对设备编号与检修历史', path: '/device', tag: '设备' }
    ]
  }
  return [
    { no: '01', title: '巡检任务', desc: `当前完成率 ${completion}%`, path: '/inspection', tag: '巡检' },
    { no: '02', title: '缺陷上报', desc: `${defects} 项缺陷待处理`, path: '/defect', tag: '缺陷', count: defects },
    { no: '03', title: '工单处置', desc: `${orders} 张待闭环${overdueOrders ? ` · ${overdueOrders} 张超期` : ''}`, path: '/work-order', tag: '工单', count: orders }
  ]
})

/** 本周期缺陷合计与环比变化（上周为 0 时展示「上周 0 项」，而非误导性的「无对比基准」）。 */
const currTotal = computed(() => trend.value.reduce((s, t) => s + t.count, 0))
const deltaPct = computed(() => {
  if (!prevTotal.value) return null
  return Math.round(((currTotal.value - prevTotal.value) / prevTotal.value) * 100)
})
/** 是否真的取到了对比基准（拉取 2N 天数据即视为有基准，即便上周为 0）。 */
const hasBaseline = computed(() => prevTotal.value > 0 || trend.value.length > 0)
const loading = ref(false)
const trendRef = ref<HTMLElement>()
const typeRef = ref<HTMLElement>()

const RANGE_OPTIONS = [
  { label: '近 7 天', value: 7 },
  { label: '近 14 天', value: 14 },
  { label: '近 30 天', value: 30 }
]

/** 自动刷新（借鉴 Grafana / Metabase 的看板 auto-refresh 模式）。 */
const autoRefresh = ref(0)
const REFRESH_OPTIONS = [
  { label: '自动刷新 关', value: 0 },
  { label: '每 30 秒', value: 30 },
  { label: '每 60 秒', value: 60 }
]
const lastUpdated = ref('')
let refreshTimer: number | undefined

let trendChart: echarts.ECharts | null = null
let typeChart: echarts.ECharts | null = null

type Tone = 'success' | 'warning' | 'danger'
const healthTone = (v: number): Tone => (v < 60 ? 'danger' : v < 80 ? 'warning' : 'success')
/** 完成率用更宽容的色阶：过半即为预警而非错误。 */
const rateTone = (v: number): Tone => (v < 40 ? 'danger' : v < 80 ? 'warning' : 'success')

/** 拉取接线图数据：设备台账 + 未闭环缺陷计数。 */
async function loadDiagram() {
  try {
    const [dv, df] = await Promise.all([
      deviceApi.page({ pageNum: 1, pageSize: 100 }),
      defectApi.page({ pageNum: 1, pageSize: 50, status: 'OPEN' })
    ])
    diagramDevices.value = dv.records || []
    const map: Record<number, number> = {}
    for (const d of df.records || []) {
      if (d.deviceId != null) map[d.deviceId] = (map[d.deviceId] || 0) + 1
    }
    openDefectMap.value = map
  } catch {
    // 接线图数据缺失时不阻塞看板其余部分
  }
}

/** 点击接线图设备：携带巡检指令直达工作台（跨页指令交接）。 */
function inspectFromDiagram(device: any) {
  localStorage.setItem('pi-pending-cmd', `巡检 ${device.deviceName}`)
  window.location.hash = ''
  router.push('/chat')
}

async function load() {
  loading.value = true
  try {
    overview.value = await dashboardApi.overview()
    if (auth?.role === 'ADMIN') {
      userApi.page({ status: 'PENDING', pageNum: 1, pageSize: 1 })
        .then(r => { pendingUserCount.value = Number(r.total || 0) })
        .catch(() => { pendingUserCount.value = 0 })
    }
    await loadTrendOnly()
    renderType()
    loadDiagram()
  } finally {
    loading.value = false
    lastUpdated.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  }
}

function applyAutoRefresh(seconds: number) {
  if (refreshTimer) window.clearInterval(refreshTimer)
  refreshTimer = undefined
  // 页面不可见时暂停轮询（Page Visibility 最佳实践）
  if (seconds > 0 && !document.hidden) refreshTimer = window.setInterval(load, seconds * 1000)
}

function onVisibility() {
  applyAutoRefresh(autoRefresh.value)
  if (!document.hidden && autoRefresh.value > 0) load()
}

/** 取 2N 天数据，前 N 天作为环比基准。 */
async function loadTrendOnly() {
  const n = rangeDays.value
  const all = await dashboardApi.defectTrend(n * 2)
  prevTotal.value = all.slice(0, n).reduce((s, t) => s + t.count, 0)
  trend.value = all.slice(n)
  await nextTick()
  renderTrend()
}

function renderTrend() {
  if (!trendRef.value) return
  trendChart = trendChart || echarts.init(trendRef.value)
  trendChart.setOption({
    color: CHART_COLORS,
    tooltip: { trigger: 'axis', borderColor: '#e6e3dc', textStyle: { color: '#26292e' } },
    grid: { left: 44, right: 36, bottom: 34, top: 30 },
    xAxis: {
      type: 'category',
      data: trend.value.map(t => t.date.slice(5)),
      axisLine: { lineStyle: { color: '#e6e3dc' } },
      axisTick: { show: false },
      axisLabel: { color: '#9aa0a8' }
    },
    yAxis: {
      type: 'value', minInterval: 1,
      splitLine: { lineStyle: { color: '#efede8' } },
      axisLabel: { color: '#9aa0a8' }
    },
    series: [{
      type: 'line', smooth: true, symbolSize: 5,
      lineStyle: { width: 2, color: '#b0621c' },
      itemStyle: { color: '#b0621c' },
      areaStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: 'rgba(176,98,28,.14)' },
          { offset: 1, color: 'rgba(176,98,28,.01)' }
        ])
      },
      data: trend.value.map(t => t.count)
    }]
  }, true)
}

function renderType() {
  if (!typeRef.value) return
  typeChart = typeChart || echarts.init(typeRef.value)
  const byType = overview.value.defectByType || {}
  const data = Object.keys(byType).map(k => ({ name: label(DEFECT_TYPE_LABEL, k), value: byType[k] }))
  typeChart.setOption({
    color: CHART_COLORS,
    tooltip: { trigger: 'item', borderColor: '#e6e3dc', textStyle: { color: '#26292e' } },
    legend: { bottom: 0, icon: 'circle', itemWidth: 8, itemHeight: 8, textStyle: { color: '#5c636d' } },
    series: [{
      type: 'pie',
      radius: ['48%', '68%'],
      center: ['50%', '42%'],
      itemStyle: { borderColor: '#fff', borderWidth: 2 },
      label: { show: false },
      emphasis: { label: { show: false } },
      data
    }],
    graphic: data.length ? [] : [{
      type: 'text', left: 'center', top: 'middle',
      style: { text: '暂无缺陷数据', fill: '#9aa0a8', fontSize: 13 }
    }]
  }, true)
}

function onResize() {
  trendChart?.resize()
  typeChart?.resize()
}

watch(rangeDays, loadTrendOnly)

onMounted(() => {
  load()
  window.addEventListener('resize', onResize)
  document.addEventListener('visibilitychange', onVisibility)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  document.removeEventListener('visibilitychange', onVisibility)
  if (refreshTimer) window.clearInterval(refreshTimer)
  trendChart?.dispose()
  typeChart?.dispose()
})
</script>

<template>
  <div class="page" v-loading="loading">
    <PageHeader title="运维看板" desc="配电房设备健康度、缺陷分布与巡检执行情况总览">
      <span v-if="lastUpdated" class="updated-at">更新于 {{ lastUpdated }}</span>
      <el-select v-model="autoRefresh" style="width:130px" size="default" @change="applyAutoRefresh">
        <el-option v-for="o in REFRESH_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
      </el-select>
      <el-select v-model="rangeDays" style="width:110px" size="default">
        <el-option v-for="o in RANGE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
      </el-select>
      <el-button @click="load">刷新</el-button>
      <el-button type="primary" plain @click="$router.push('/screen')">数据大屏</el-button>
    </PageHeader>

    <section class="duty-rail" aria-label="当前岗位任务">
      <div class="duty-rail__who">
        <span class="mono">ON DUTY / 当前身份</span>
        <b>{{ auth?.realName || '值班人员' }}</b>
        <em>{{ roleLabel }} · {{ auth?.username }}</em>
      </div>
      <div class="duty-rail__tasks">
        <button v-for="t in roleTasks" :key="t.path + t.no" class="duty-task"
                :class="{ 'is-hot': (t.count || 0) > 0, 'is-zero': t.count === 0 }" @click="router.push(t.path)">
          <span class="duty-task__no mono">{{ t.no }}</span>
          <span class="duty-task__body">
            <b>{{ t.title }}</b>
            <em>{{ t.desc }}</em>
          </span>
          <span class="duty-task__tag mono">{{ t.tag }}</span>
          <span class="duty-task__arrow">→</span>
        </button>
      </div>
      <button class="duty-rail__help" title="进入智能巡检工作台" @click="router.push('/chat')">
        <span class="mono">AI / WORKBENCH</span>
        <b>一句话下达任务</b>
        <em>进入智能巡检工作台</em>
      </button>
    </section>

    <section class="panel panel--flush diagram-panel">
      <div class="diagram-head">
        <span class="panel__title">配电房一次接线图</span>
        <span class="diagram-hint">点击设备可发起智能巡检 · 图元颜色代表健康度（绿 ≥90 / 灰 ≥80 / 橙 ≥60 / 红 &lt;60）</span>
      </div>
      <div class="diagram-body">
        <OneLineDiagram :devices="diagramDevices" :open-defects="openDefectMap" @select="inspectFromDiagram" />
      </div>
    </section>

    <div class="stat-grid">
      <StatCard label="设备总数" :value="overview.deviceTotal ?? 0" unit="台" />
      <StatCard label="运行中" :value="overview.deviceRunning ?? 0" unit="台" tone="success" />
      <StatCard label="平均健康度" :value="overview.avgHealthScore ?? 0" :tone="healthTone(overview.avgHealthScore ?? 0)" />
      <StatCard label="设备健康率" :value="overview.healthyRate ?? 0" unit="%" :tone="healthTone(overview.healthyRate ?? 0)" />
      <StatCard label="巡检完成率" :value="overview.inspectionCompletionRate ?? 0" unit="%" :tone="rateTone(overview.inspectionCompletionRate ?? 0)" />
      <StatCard label="缺陷总数" :value="overview.defectTotal ?? 0" unit="项" tone="warning" />
    </div>

    <div class="grid-2">
      <section class="panel">
        <div class="panel__head">
          <div class="panel__title">缺陷趋势</div>
          <div class="trend-meta">
            <span>近 {{ rangeDays }} 天 <b class="tnum">{{ currTotal }}</b> 项</span>
            <span v-if="deltaPct !== null && prevTotal >= 5"
                  :class="['trend-delta', deltaPct > 0 ? 'is-up' : deltaPct < 0 ? 'is-down' : '']">
              较前 {{ rangeDays }} 天 {{ deltaPct > 0 ? '+' : '' }}{{ deltaPct }}%
            </span>
            <span v-else-if="hasBaseline" class="trend-delta">前 {{ rangeDays }} 天 {{ prevTotal }} 项</span>
            <span v-else class="trend-delta">无对比基准</span>
          </div>
        </div>
        <div ref="trendRef" style="height:300px"></div>
      </section>
      <section class="panel">
        <div class="panel__head">
          <div class="panel__title">缺陷类型分布</div>
        </div>
        <div ref="typeRef" style="height:300px"></div>
      </section>
    </div>

    <div class="grid-2">
      <section class="panel">
        <div class="panel__head"><div class="panel__title">缺陷等级分布</div></div>
        <div v-if="Object.keys(overview.defectByLevel || {}).length" class="level-list">
          <div v-for="(v, k) in (overview.defectByLevel || {})" :key="k" class="level-row">
            <span class="level-name">{{ label(DEFECT_LEVEL_LABEL, k) }}</span>
            <div class="level-bar">
              <span class="level-bar__fill" :style="{ width: Math.min(Number(v) * 12, 100) + '%' }"></span>
            </div>
            <span class="level-count tnum">{{ v }}</span>
          </div>
        </div>
        <div v-else class="empty-note">暂无缺陷记录</div>
      </section>

      <section class="panel">
        <div class="panel__head"><div class="panel__title">各类型设备平均健康度</div></div>
        <div v-if="Object.keys(overview.healthByType || {}).length" class="level-list">
          <div v-for="(v, k) in (overview.healthByType || {})" :key="k" class="level-row">
            <span class="level-name">{{ label(DEVICE_TYPE_LABEL, k) }}</span>
            <div class="level-bar">
              <span class="level-bar__fill is-health" :class="`is-${healthTone(Number(v))}`"
                    :style="{ width: Math.min(Number(v), 100) + '%' }"></span>
            </div>
            <span class="level-count tnum">{{ v }}</span>
          </div>
        </div>
        <div v-else class="empty-note">暂无设备数据</div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.duty-rail {
  display: grid; grid-template-columns: 158px minmax(0, 1fr) 204px;
  background: var(--bg-surface); border: 1px solid var(--border);
}
.duty-rail__who { padding: 13px 16px; background: var(--ink-950); color: #e8e6e1; display: flex; flex-direction: column; gap: 3px; justify-content: center; }
.duty-rail__who span { font-size: 8px; letter-spacing: .12em; color: var(--ink-400); }
.duty-rail__who b { font-size: 13px; font-weight: 600; color: #f4f3f0; }
.duty-rail__who em { font-style: normal; font-family: var(--font-mono); font-size: 9px; color: var(--ink-400); }
.duty-rail__tasks { display: flex; min-width: 0; }
.duty-task {
  flex: 1; min-width: 0; display: grid; grid-template-columns: 20px minmax(0,1fr) auto;
  grid-template-rows: auto auto; gap: 2px 9px; align-items: center;
  text-align: left; padding: 12px 14px; border: 0; border-right: 1px solid var(--border-soft);
  background: transparent; cursor: pointer; font-family: inherit;
  transition: background .15s;
}
.duty-task:last-child { border-right: none; }
.duty-task:hover { background: var(--bg-subtle); }
.duty-task.is-hot { background: #fdfaf5; }
.duty-task.is-zero { opacity: .62; }
.duty-task.is-zero:hover { opacity: 1; }
.duty-task__no { grid-row: 1 / span 2; font-size: 9px; color: #b0621c; align-self: start; padding-top: 2px; }
.duty-task__body { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.duty-task__body b { font-size: 11.5px; font-weight: 500; color: var(--text-strong); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.duty-task__body em { font-style: normal; font-size: 9.5px; color: var(--text-subtle); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.duty-task__tag { align-self: start; font-size: 8px; color: var(--text-subtle); border: 1px solid var(--border); padding: 1px 4px; }
.duty-task__arrow { display: none; }
.duty-rail__help {
  border: 0; border-left: 1px solid var(--border); background: var(--bg-subtle);
  display: flex; flex-direction: column; justify-content: center; gap: 2px;
  text-align: left; padding: 12px 16px; cursor: pointer; font-family: inherit;
}
.duty-rail__help span { font-size: 8px; letter-spacing: .12em; color: #b0621c; }
.duty-rail__help b { font-size: 11px; font-weight: 500; color: var(--text-strong); }
.duty-rail__help em { font-style: normal; font-size: 9px; color: var(--text-subtle); }
.duty-rail__help:hover { background: var(--bg-muted); }

.diagram-panel { margin-bottom: 2px; }
.diagram-head { display: flex; align-items: baseline; justify-content: space-between; padding: 12px 16px 0; }
.diagram-hint { font-size: 11px; color: var(--text-subtle); }
.diagram-body { height: 196px; padding: 2px 10px 6px; }
.grid-2 { display: grid; grid-template-columns: 1.4fr 1fr; gap: 16px; }
.grid-2:last-of-type { grid-template-columns: 1fr 1fr; }

.trend-meta { display: flex; align-items: center; gap: 10px; font-size: 12px; color: var(--text-muted); }
.updated-at { font-size: 11px; color: var(--text-subtle); margin-right: 4px; }
.trend-meta b { color: var(--text-strong); }
.trend-delta { padding: 1px 6px; border-radius: var(--radius-xs); background: var(--bg-muted); }
.trend-delta.is-up { color: var(--danger); background: var(--danger-bg); }
.trend-delta.is-down { color: var(--success); background: var(--success-bg); }

.level-list { display: flex; flex-direction: column; gap: 14px; padding-top: 4px; }
.level-row { display: flex; align-items: center; gap: 12px; }
.level-name { width: 84px; flex: 0 0 auto; font-size: 13px; color: var(--text-muted); }
.level-bar { flex: 1; height: 8px; background: var(--bg-muted); border-radius: 4px; overflow: hidden; }
.level-bar__fill { display: block; height: 100%; border-radius: 4px; background: #8a8f98; }
.level-bar__fill.is-health.is-success { background: #2e7d4f; }
.level-bar__fill.is-health.is-warning { background: #a86a12; }
.level-bar__fill.is-health.is-danger { background: #b03a2c; }
.level-count { width: 52px; text-align: right; font-size: 13px; color: var(--text); font-weight: 600; }

@media (max-width: 1100px) {
  .duty-rail { grid-template-columns: 150px minmax(0, 1fr); }
  .duty-rail__help { display: none; }
  .duty-task { padding: 10px 11px; }
  .duty-task__body b { font-size: 11px; }
  .grid-2, .grid-2:last-of-type { grid-template-columns: 1fr; }
}
@media (max-width: 760px) {
  .duty-rail { grid-template-columns: 1fr; }
  .duty-rail__who { flex-direction: row; align-items: baseline; gap: 8px; flex-wrap: wrap; }
  .duty-rail__tasks { flex-direction: column; }
  .duty-task { border-right: none; border-top: 1px solid var(--border-soft); }
  .duty-task__body b, .duty-task__body em { white-space: normal; }
}
</style>