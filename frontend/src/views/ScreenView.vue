<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import { dashboardApi, defectApi, deviceApi, workOrderApi } from '../api'
import OneLineDiagram from '../components/OneLineDiagram.vue'
import { DEFECT_TYPE_LABEL, ORDER_STATUS_LABEL, label } from '../utils/options'

/**
 * 运维数据大屏：电网调度室风格。
 * 真中性炭灰底（不偏蓝）、发丝线面板、等宽数字、单一琥珀信号色。
 * 无发光、无折角装饰——克制即权威。30s 自动刷新（页面不可见时暂停）。
 */
const router = useRouter()
const overview = ref<Record<string, any>>({})
const trend = ref<Array<{ date: string; count: number }>>([])
const devices = ref<any[]>([])
const orders = ref<any[]>([])
const defects = ref<any[]>([])
const now = ref('')
const loading = ref(false)

const clock = ref<number | undefined>()
const timer = ref<number | undefined>()

/* 大屏配色（真中性暗底专用，低彩度） */
const C = {
  accent: '#d08a45', success: '#4ea578', warning: '#d99a3d', danger: '#d95f4e',
  text: '#9ba1a9', strong: '#eceef1', dim: '#6b7078', grid: 'rgba(255,255,255,0.06)'
}
const TYPE_COLORS = ['#d08a45', '#4ea578', '#8a94a6', '#c96f5e', '#9d8f7a', '#7d8a96']

/** deviceId → 未闭环缺陷数（驱动接线图角标） */
const openDefectMap = computed(() => {
  const map: Record<number, number> = {}
  for (const d of defects.value) {
    if (d.deviceId != null && d.status !== 'CLOSED') map[d.deviceId] = (map[d.deviceId] || 0) + 1
  }
  return map
})

/** 大屏点击设备 → 带指令去工作台巡检 */
function goInspect(device: any) {
  localStorage.setItem('pi-pending-cmd', `巡检 ${device.deviceName}`)
  router.push('/chat')
}

/** 演示黄金按钮：Agent 自主完成全站巡检并生成报告 */
function fireFullInspection() {
  localStorage.setItem('pi-pending-cmd', '巡检全部设备')
  router.push('/chat')
}

/* 最新动态：缺陷 + 工单按完整时间排序，展示「MM-dd HH:mm」避免跨天交错 */
const feed = computed(() => {
  const items = [
    ...defects.value.map((d: any) => ({
      dt: String(d.createTime || ''), kind: '缺陷',
      no: d.defectNo, text: `${label(DEFECT_TYPE_LABEL, d.defectType)} · ${d.description || ''}`
    })),
    ...orders.value.map((o: any) => ({
      dt: String(o.createTime || ''), kind: '工单',
      no: o.orderNo, text: `${o.title} · ${label(ORDER_STATUS_LABEL, o.status)}`
    }))
  ]
  return items
    .sort((a, b) => b.dt.localeCompare(a.dt))
    .slice(0, 12)
    .map(x => ({ ...x, time: x.dt.length >= 16 ? x.dt.slice(5, 16) : x.dt }))
})

/** 条数足够时复制一份实现无缝滚动 */
const rollList = computed(() => (feed.value.length > 6 ? [...feed.value, ...feed.value] : feed.value))

const gaugeRef = ref<HTMLElement>()
const trendRef = ref<HTMLElement>()
const typeRef = ref<HTMLElement>()
const orderRef = ref<HTMLElement>()
let charts: echarts.ECharts[] = []  // 槽位复用：同一下标只 init 一次

function chartOf(el: HTMLElement | undefined, slot: number): echarts.ECharts {
  if (charts[slot]) return charts[slot]
  const c = echarts.init(el!)
  charts[slot] = c
  return c
}

async function load() {
  loading.value = true
  try {
    const [ov, tr, dv, od, df] = await Promise.all([
      dashboardApi.overview(),
      dashboardApi.defectTrend(30),
      deviceApi.page({ pageNum: 1, pageSize: 100 }),
      workOrderApi.page({ pageNum: 1, pageSize: 100 }),
      defectApi.page({ pageNum: 1, pageSize: 20 })
    ])
    overview.value = ov
    trend.value = tr
    devices.value = dv.records || []
    orders.value = od.records || []
    defects.value = df.records || []
    render()
  } finally {
    loading.value = false
  }
}

function baseText() {
  return { color: C.text, fontSize: 12 }
}

function render() {
  /* 平均健康度仪表盘（扁平琥珀弧，无渐变发光） */
  const gauge = chartOf(gaugeRef.value, 0)
  gauge.setOption({
    series: [{
      type: 'gauge', center: ['50%', '58%'], radius: '92%',
      startAngle: 210, endAngle: -30, min: 0, max: 100,
      progress: { show: true, width: 10, roundCap: false, itemStyle: { color: C.accent } },
      axisLine: { lineStyle: { width: 10, color: [[1, 'rgba(255,255,255,0.08)']] } },
      axisTick: { show: false }, splitLine: { show: false },
      axisLabel: { show: false }, pointer: { show: false }, anchor: { show: false },
      title: { offsetCenter: [0, '32%'], color: C.dim, fontSize: 12 },
      detail: {
        valueAnimation: true, offsetCenter: [0, '-8%'],
        fontSize: 40, fontWeight: 550, color: C.strong,
        fontFamily: 'Inter Variable, system-ui, sans-serif'
      },
      data: [{ value: Number(overview.value.avgHealthScore ?? 0) }]
    }]
  }, true)

  /* 缺陷趋势（30 天面积图，琥珀主线 + 极淡填充） */
  const tr = chartOf(trendRef.value, 1)
  tr.setOption({
    grid: { left: 44, right: 20, bottom: 28, top: 24 },
    tooltip: {
      trigger: 'axis', backgroundColor: '#1c1d21', borderColor: 'rgba(255,255,255,0.1)',
      textStyle: { color: '#eceef1' }
    },
    xAxis: { type: 'category', data: trend.value.map(t => t.date.slice(5)),
      axisLine: { lineStyle: { color: C.grid } }, axisLabel: { ...baseText(), interval: 4 }, axisTick: { show: false } },
    yAxis: { type: 'value', minInterval: 1,
      splitLine: { lineStyle: { color: C.grid } }, axisLabel: baseText() },
    series: [{
      type: 'line', smooth: true, symbol: 'circle', symbolSize: 4,
      lineStyle: { width: 2, color: C.accent },
      itemStyle: { color: C.accent },
      areaStyle: { color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
        { offset: 0, color: 'rgba(208,138,69,0.22)' },
        { offset: 1, color: 'rgba(208,138,69,0.01)' }
      ]) },
      data: trend.value.map(t => t.count)
    }]
  }, true)

  /* 缺陷类型分布（环形，低彩度色板） */
  const tp = chartOf(typeRef.value, 2)
  const byType = overview.value.defectByType || {}
  tp.setOption({
    color: TYPE_COLORS,
    tooltip: { backgroundColor: '#1c1d21', borderColor: 'rgba(255,255,255,0.1)', textStyle: { color: '#eceef1' } },
    legend: { bottom: 0, icon: 'circle', itemWidth: 7, itemHeight: 7, textStyle: { ...baseText() } },
    series: [{
      type: 'pie', radius: ['52%', '72%'], center: ['50%', '44%'],
      itemStyle: { borderColor: '#121315', borderWidth: 2 },
      label: { show: false },
      data: Object.keys(byType).map(k => ({ name: label(DEFECT_TYPE_LABEL, k), value: byType[k] }))
    }]
  }, true)

  /* 工单状态分布（横向条，扁平单色） */
  const od = chartOf(orderRef.value, 3)
  const statusOrder = ['CREATED', 'ASSIGNED', 'HANDLING', 'ACCEPTING', 'CLOSED']
  const counts = statusOrder.map(s => orders.value.filter(o => o.status === s).length)
  od.setOption({
    grid: { left: 60, right: 34, bottom: 6, top: 8 },
    tooltip: { backgroundColor: '#1c1d21', borderColor: 'rgba(255,255,255,0.1)', textStyle: { color: '#eceef1' } },
    xAxis: { type: 'value', splitLine: { show: false }, axisLabel: { show: false } },
    yAxis: {
      type: 'category', inverse: true,
      data: statusOrder.map(s => label(ORDER_STATUS_LABEL, s)),
      axisLine: { show: false }, axisTick: { show: false },
      axisLabel: { ...baseText(), fontSize: 12 }
    },
    series: [{
      type: 'bar', barWidth: 8,
      itemStyle: { color: '#8a94a6' },
      emphasis: { itemStyle: { color: C.accent } },
      label: { show: true, position: 'right', color: C.strong, fontSize: 12, fontFamily: 'Inter Variable, system-ui, sans-serif' },
      data: counts
    }]
  }, true)
}

function onResize() { charts.forEach(c => c.resize()) }

/** 页面不可见时暂停 30s 轮询，恢复可见时立即刷一次。 */
function onVisibility() {
  if (document.hidden) {
    if (timer.value) { window.clearInterval(timer.value); timer.value = undefined }
  } else {
    if (!timer.value) timer.value = window.setInterval(load, 30000)
    load()
  }
}

onMounted(() => {
  load()
  const tick = () => { now.value = new Date().toLocaleString('zh-CN', { hour12: false }) }
  tick()
  clock.value = window.setInterval(tick, 1000)
  timer.value = window.setInterval(load, 30000)
  window.addEventListener('resize', onResize)
  document.addEventListener('visibilitychange', onVisibility)
})
onBeforeUnmount(() => {
  clock.value && window.clearInterval(clock.value)
  timer.value && window.clearInterval(timer.value)
  window.removeEventListener('resize', onResize)
  document.removeEventListener('visibilitychange', onVisibility)
  charts.forEach(c => c.dispose())
  charts = []
})
</script>

<template>
  <div class="screen" v-loading="loading" element-loading-background="rgba(13,14,16,.8)">
    <!-- 顶部：左品牌 · 中标题 · 右操作，无发光无装饰线 -->
    <header class="scr-head">
      <div class="scr-side">
        <svg class="scr-logo" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <rect x="1.5" y="1.5" width="21" height="21" rx="4.5" stroke="#6b7078" stroke-width="1.4"/>
          <line x1="5.5" y1="12" x2="18.5" y2="12" stroke="#d08a45" stroke-width="2.6" stroke-linecap="round"/>
          <line x1="9.5" y1="7" x2="9.5" y2="12" stroke="#9ba1a9" stroke-width="1.3"/>
          <line x1="15" y1="12" x2="15" y2="17" stroke="#9ba1a9" stroke-width="1.3"/>
          <circle cx="9.5" cy="6.2" r="1.5" fill="#c9cdd3"/>
          <circle cx="15" cy="17.8" r="1.5" fill="#c9cdd3"/>
        </svg>
        <span class="scr-badge tnum">PD-OPS · 01</span>
      </div>
      <h1 class="scr-title">智巡电务 · 配电房运维数据大屏</h1>
      <div class="scr-side scr-side--right">
        <span class="scr-clock tnum">{{ now }}</span>
        <button class="scr-fire" @click="fireFullInspection">
          <svg viewBox="0 0 24 24" fill="none" class="scr-fire__ico" aria-hidden="true">
            <path d="M13 2 4.5 13.5H11L10 22l8.5-11.5H12L13 2Z" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"/>
          </svg>
          一键巡检全站
        </button>
        <button class="scr-exit" @click="router.push('/dashboard')">返回看板</button>
      </div>
    </header>

    <!-- KPI 行：单一长条 + 发丝分隔 -->
    <section class="kpi-row">
      <div class="kpi"><div class="kpi__v tnum">{{ overview.deviceTotal ?? '—' }}</div><div class="kpi__l">设备总数</div></div>
      <div class="kpi"><div class="kpi__v tnum" :style="{ color: C.success }">{{ overview.deviceRunning ?? '—' }}</div><div class="kpi__l">运行中</div></div>
      <div class="kpi"><div class="kpi__v tnum">{{ overview.avgHealthScore ?? '—' }}</div><div class="kpi__l">平均健康度</div></div>
      <div class="kpi"><div class="kpi__v tnum">{{ overview.healthyRate ?? '—' }}<i>%</i></div><div class="kpi__l">设备健康率</div></div>
      <div class="kpi"><div class="kpi__v tnum" :style="{ color: C.warning }">{{ overview.defectTotal ?? '—' }}</div><div class="kpi__l">缺陷总数</div></div>
      <div class="kpi"><div class="kpi__v tnum" :style="{ color: C.danger }">{{ overview.defectOpen ?? '—' }}</div><div class="kpi__l">待处理缺陷</div></div>
      <div class="kpi"><div class="kpi__v tnum">{{ overview.orderUnclosed ?? '—' }}</div><div class="kpi__l">未闭环工单</div></div>
      <div class="kpi"><div class="kpi__v tnum">{{ overview.inspectionCompletionRate ?? '—' }}<i>%</i></div><div class="kpi__l">巡检完成率</div></div>
    </section>

    <!-- 主体三栏：左指标 / 中主视觉 / 右动态 -->
    <section class="main-grid">
      <!-- 左列 -->
      <div class="col">
        <div class="card" style="flex: 1.15">
          <div class="card__t">健康总览</div>
          <div ref="gaugeRef" class="card__b"></div>
          <div class="gauge-foot">
            <span>健康率 <b class="tnum" :style="{ color: C.success }">{{ overview.healthyRate ?? 0 }}%</b></span>
            <span>运行中 <b class="tnum" :style="{ color: C.success }">{{ overview.deviceRunning ?? 0 }}/{{ overview.deviceTotal ?? 0 }}</b></span>
          </div>
        </div>
        <div class="card" style="flex: 1">
          <div class="card__t">缺陷类型分布</div>
          <div ref="typeRef" class="card__b"></div>
        </div>
        <div class="card" style="flex: 1">
          <div class="card__t">工单状态分布</div>
          <div ref="orderRef" class="card__b"></div>
        </div>
      </div>

      <!-- 中央：主视觉 -->
      <div class="col">
        <div class="card card--hero" style="flex: 1.2">
          <div class="card__t">配电房一次接线图 <span class="card__hint">图元颜色即健康度 · 点击设备发起 AI 巡检</span></div>
          <div class="card__b diagram-wrap">
            <OneLineDiagram theme="dark" :devices="devices" :open-defects="openDefectMap" @select="goInspect" />
          </div>
        </div>
        <div class="card" style="flex: 1">
          <div class="card__t">近 30 天缺陷趋势</div>
          <div ref="trendRef" class="card__b"></div>
        </div>
      </div>

      <!-- 右列：实时动态 -->
      <div class="col">
        <div class="card" style="flex: 1">
          <div class="card__t">最新运维动态 <span class="card__live"><i></i>LIVE</span></div>
          <div class="card__b feed">
            <div class="feed__track" :class="{ 'is-rolling': feed.length > 6 }">
              <div v-for="(f, i) in rollList" :key="i" class="feed__row">
                <span class="feed__time tnum">{{ f.time }}</span>
                <span class="feed__tag" :class="f.kind === '缺陷' ? 'is-defect' : 'is-order'">{{ f.kind }}</span>
                <span class="feed__no tnum">{{ f.no }}</span>
                <span class="feed__text">{{ f.text }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.screen {
  height: 100%;
  display: flex; flex-direction: column;
  background: #0d0e10;
  color: #c9cdd3;
  padding: 16px 22px 18px;
  gap: 14px;
  overflow: hidden;
}

/* ---------- 头部 ---------- */
.scr-head { display: grid; grid-template-columns: 1fr auto 1fr; align-items: center; }
.scr-side { display: flex; align-items: center; gap: 10px; }
.scr-side--right { justify-content: flex-end; }
.scr-logo { width: 22px; height: 22px; }
.scr-title {
  margin: 0; font-size: 19px; font-weight: 600; letter-spacing: .18em;
  color: #eceef1; white-space: nowrap; text-align: center;
}
.scr-badge {
  font-size: 10px; letter-spacing: .18em; color: #6b7078;
  border: 1px solid rgba(255, 255, 255, 0.12); border-radius: 3px; padding: 3px 8px;
}
.scr-clock { font-size: 12.5px; color: #9ba1a9; letter-spacing: .04em; }
.scr-exit {
  font-size: 12px; color: #9ba1a9; background: transparent;
  border: 1px solid rgba(255, 255, 255, 0.14); border-radius: 6px;
  padding: 5px 12px; cursor: pointer; transition: all .15s ease;
}
.scr-exit:hover { color: #eceef1; border-color: rgba(255, 255, 255, 0.3); }
.scr-fire {
  display: inline-flex; align-items: center; gap: 6px;
  font-size: 12px; font-weight: 600; color: #121315;
  background: #d08a45;
  border: none; border-radius: 6px;
  padding: 6px 14px; cursor: pointer; letter-spacing: .04em;
  transition: background .15s ease;
}
.scr-fire:hover { background: #e09c55; }
.scr-fire__ico { width: 13px; height: 13px; }

/* ---------- KPI：单条 + 发丝分隔 ---------- */
.kpi-row {
  display: grid; grid-template-columns: repeat(8, 1fr);
  background: #141518;
  border: 1px solid rgba(255, 255, 255, 0.07);
  border-radius: 8px;
  overflow: hidden;
}
.kpi { padding: 14px 18px 12px; border-left: 1px solid rgba(255, 255, 255, 0.05); }
.kpi:first-child { border-left: none; }
.kpi__v {
  font-size: 26px; font-weight: 550; color: #eceef1; line-height: 1.1;
  letter-spacing: -0.02em;
}
.kpi__v i { font-style: normal; font-size: 12px; margin-left: 2px; color: #6b7078; }
.kpi__l { font-size: 11px; color: #6b7078; margin-top: 4px; letter-spacing: .08em; }
@media (max-width: 1500px) {
  .kpi-row { grid-template-columns: repeat(4, 1fr); }
  .kpi:nth-child(n+5) { border-top: 1px solid rgba(255, 255, 255, 0.05); }
  .kpi:nth-child(5) { border-left: none; }
}

/* ---------- 主体三栏 ---------- */
.main-grid {
  flex: 1; min-height: 0;
  display: grid; gap: 14px;
  grid-template-columns: 1.05fr 2.25fr 1.05fr;
}
.col { display: flex; flex-direction: column; gap: 14px; min-height: 0; min-width: 0; }

/* ---------- 面板：扁平 + 发丝线，无折角无发光 ---------- */
.card {
  position: relative;
  background: #141518;
  border: 1px solid rgba(255, 255, 255, 0.07);
  border-radius: 8px;
  display: flex; flex-direction: column;
  padding: 12px 16px 10px;
  min-height: 0; min-width: 0;
}
.card--hero { border-color: rgba(208, 138, 69, 0.22); }

.card__t {
  display: flex; align-items: center; gap: 8px;
  font-size: 11px; color: #9ba1a9; letter-spacing: .14em;
  padding: 0 0 8px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.05);
  margin-bottom: 6px;
  text-transform: uppercase;
}
.card__hint { font-size: 10px; color: #6b7078; letter-spacing: .02em; margin-left: auto; text-transform: none; }
.card__b { flex: 1; min-height: 0; }

/* LIVE 指示：琥珀呼吸点 */
.card__live {
  margin-left: auto; display: inline-flex; align-items: center; gap: 6px;
  font-size: 9px; letter-spacing: .2em; color: #d08a45;
  font-family: var(--font-mono);
}
.card__live i {
  width: 5px; height: 5px; border-radius: 50%; background: #d08a45;
  animation: pulse 2s ease-in-out infinite;
}
@keyframes pulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.3; } }

/* 仪表盘底部副指标行 */
.gauge-foot {
  display: flex; justify-content: space-around;
  font-size: 12px; color: #6b7078; padding: 0 0 4px;
}
.gauge-foot b { font-weight: 600; margin-left: 4px; }

.diagram-wrap { display: flex; align-items: center; }

/* ---------- 动态滚动列 ---------- */
.feed { overflow: hidden; position: relative; }
.feed__track { display: flex; flex-direction: column; gap: 2px; }
.feed__track.is-rolling { animation: feedScroll 26s linear infinite; }
.feed__track.is-rolling:hover { animation-play-state: paused; }
@keyframes feedScroll {
  from { transform: translateY(0); }
  to { transform: translateY(-50%); }
}
.feed__row {
  display: flex; align-items: center; gap: 8px;
  font-size: 12px; padding: 6px 4px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.04);
  white-space: nowrap; overflow: hidden;
}
.feed__time { color: #6b7078; flex: 0 0 auto; font-family: var(--font-mono); font-size: 11px; }
.feed__tag { flex: 0 0 auto; font-size: 10px; padding: 0 6px; border-radius: 3px; line-height: 1.7; }
.feed__tag.is-defect { color: #d99a3d; border: 1px solid rgba(217, 154, 61, 0.3); }
.feed__tag.is-order { color: #9ba1a9; border: 1px solid rgba(255, 255, 255, 0.14); }
.feed__no { color: #9ba1a9; flex: 0 0 auto; }
.feed__text { color: #c9cdd3; overflow: hidden; text-overflow: ellipsis; }
</style>
