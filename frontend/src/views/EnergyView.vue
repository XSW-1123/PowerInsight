<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import * as echarts from 'echarts'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { energyApi, telemetryApi, deviceApi } from '../api'
import PageHeader from '../components/PageHeader.vue'
import StatCard from '../components/StatCard.vue'

/**
 * 能耗与双碳：校园配电房的能源视角。
 * 负荷曲线 / 峰谷结构 / 碳排折算 / 规则化节能建议 / 主动预警。
 * 遥测为模型驱动（校园典型日负荷曲线），接口形态与真实电表采集一致，
 * 接入智能电表后可直接替换为真实数据。
 */
const router = useRouter()
const loading = ref(false)
const ov = ref<Record<string, any>>({})
const alerts = ref<Array<Record<string, any>>>([])
const curveRef = ref<HTMLElement>()
let curveChart: echarts.ECharts | null = null

const telemetryVisible = ref(false)
const telemetryStatus = ref<Record<string, any>>({})
const sourceRef = ref(`campus-confirmed-${new Date().toISOString().slice(0, 10)}`)
const csvFile = ref<File | null>(null)
const importing = ref(false)
const importResult = ref<Record<string, any> | null>(null)

const historyVisible = ref(false)
const historyLoading = ref(false)
const historyResult = ref<Record<string, any> | null>(null)
const historyDevices = ref<Array<Record<string, any>>>([])
const historyDeviceId = ref<number | undefined>()
const historyRange = ref<string[]>(defaultHistoryRange())

function defaultHistoryRange(): string[] {
  const end = new Date()
  const start = new Date(end.getTime() - 6 * 24 * 3600 * 1000)
  start.setHours(0, 0, 0, 0)
  const fmt = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}T${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}:00`
  return [fmt(start), fmt(end)]
}

async function openHistory() {
  historyVisible.value = true
  if (!historyDevices.value.length) {
    const res = await deviceApi.page({ pageNum: 1, pageSize: 100 })
    historyDevices.value = res.records || []
  }
  if (!historyResult.value) await loadHistory()
}

async function loadHistory() {
  if (!historyRange.value?.[0] || !historyRange.value?.[1]) {
    ElMessage.warning('请选择完整的起止时间')
    return
  }
  historyLoading.value = true
  try {
    historyResult.value = await energyApi.history({
      start: historyRange.value[0],
      end: historyRange.value[1],
      deviceId: historyDeviceId.value
    })
  } finally {
    historyLoading.value = false
  }
}

function methodLabel(v: string) {
  return ({
    METER_CUMULATIVE: '电表累计值差值',
    POWER_INTEGRATION: '有功功率梯形积分',
    MIXED: '累计值 + 功率积分混合',
    INSUFFICIENT_DATA: '无足够真实数据'
  } as Record<string, string>)[v] || v
}

function chooseCsv(event: Event) {
  const input = event.target as HTMLInputElement
  csvFile.value = input.files?.[0] || null
}

async function openTelemetry() {
  telemetryVisible.value = true
  telemetryStatus.value = await telemetryApi.status()
}

async function submitTelemetry() {
  if (!csvFile.value || !sourceRef.value.trim()) {
    ElMessage.warning('请选择 CSV 文件并填写可追溯的数据来源')
    return
  }
  importing.value = true
  try {
    importResult.value = await telemetryApi.importCsv(csvFile.value, sourceRef.value.trim())
    telemetryStatus.value = await telemetryApi.status()
    await load()
    ElMessage.success(`已接收 ${importResult.value.accepted} 条，重复 ${importResult.value.duplicates} 条，隔离 ${importResult.value.rejected} 条`)
  } finally {
    importing.value = false
  }
}

const HOURS = Array.from({ length: 24 }, (_, i) => `${String(i).padStart(2, '0')}:00`)

const AXIS = { color: '#9aa0a8' }
const GRID_LINE = { lineStyle: { color: '#efede8' } }

/** 峰/平/谷占比（%） */
function pct(v?: number) {
  const total = (ov.value.peakKwh ?? 0) + (ov.value.flatKwh ?? 0) + (ov.value.valleyKwh ?? 0)
  if (!total || v == null) return 0
  return Math.round(v / total * 1000) / 10
}

async function load() {
  loading.value = true
  try {
    const [o, curve, al] = await Promise.all([energyApi.overview(), energyApi.loadCurve(), energyApi.alerts()])
    ov.value = o
    alerts.value = al || []
    await nextTick()
    renderCurve(curve)
  } finally {
    loading.value = false
  }
}

function renderCurve(curve: { nowHour: number; rooms: Array<{ room: string; kw: number[]; temp: number[] }> }) {
  if (!curveRef.value) return
  curveChart = curveChart || echarts.init(curveRef.value)
  const palette = ['#b0621c', '#2e7d4f']
  curveChart.setOption({
    tooltip: { trigger: 'axis', borderColor: '#e6e3dc', textStyle: { color: '#26292e' } },
    legend: { top: 0, right: 0, icon: 'roundRect', itemWidth: 14, itemHeight: 3, textStyle: { color: '#5c636d' } },
    grid: { left: 48, right: 16, bottom: 28, top: 34 },
    xAxis: {
      type: 'category', data: HOURS, boundaryGap: false,
      axisLine: { lineStyle: { color: '#e6e3dc' } }, axisTick: { show: false }, axisLabel: { ...AXIS, interval: 3 }
    },
    yAxis: {
      type: 'value', name: 'kW', nameTextStyle: { color: '#9aa0a8' },
      splitLine: GRID_LINE, axisLabel: AXIS
    },
    series: curve.rooms.map((r, i) => ({
      name: `${r.room} 配电房`, type: 'line', smooth: true, symbol: 'none',
      lineStyle: { width: 2, color: palette[i % palette.length] },
      itemStyle: { color: palette[i % palette.length] },
      areaStyle: i === 0 ? {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: 'rgba(176,98,28,.10)' }, { offset: 1, color: 'rgba(176,98,28,.01)' }
        ])
      } : undefined,
      data: r.kw,
      markLine: {
        silent: true, symbol: 'none',
        lineStyle: { color: '#b03a2c', type: 'dashed', width: 1 },
        label: { formatter: '当前', color: '#b03a2c', fontSize: 10 },
        data: [{ xAxis: curve.nowHour }]
      }
    }))
  }, true)
}

function alertTone(level: string) {
  return level === 'CRITICAL' ? 'is-danger' : level === 'WARNING' ? 'is-warning' : 'is-primary'
}

function onResize() { curveChart?.resize() }

onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  curveChart?.dispose()
})
</script>

<template>
  <div class="page" v-loading="loading">
    <PageHeader title="能耗与双碳" desc="负荷曲线 · 峰谷结构 · 碳排折算 · 主动预警——从「保安全」到「管能耗」">
      <el-tag v-if="ov.dataSource" :type="ov.dataSource === 'SIMULATION' ? 'warning' : 'success'" effect="plain">
        {{ ov.dataSource === 'SIMULATION' ? '模型演示数据 · 非现场表计' : '部分真实遥测 · 非全量实测' }}
      </el-tag>
      <el-button @click="openTelemetry">现场遥测接入</el-button>
      <el-button @click="openHistory">历史电量核算</el-button>
      <el-button @click="load">刷新</el-button>
    </PageHeader>
    <div v-if="ov.dataQuality" class="data-provenance">{{ ov.dataQuality }}</div>

    <div class="stat-grid">
      <StatCard label="今日电量" :value="ov.todayKwh ?? 0" unit="kWh" />
      <StatCard label="本月累计电量" :value="ov.monthKwh ?? 0" unit="kWh" />
      <StatCard label="今日碳排放" :value="ov.carbonTodayKg ?? 0" unit="kg" />
      <StatCard label="本月等效植树" :value="ov.treesEquiv ?? 0" unit="棵" tone="success" />
      <StatCard label="当前负荷率" :value="ov.loadRateNow ?? 0" unit="%" :tone="(ov.loadRateNow ?? 0) > 75 ? 'danger' : (ov.loadRateNow ?? 0) < 35 ? 'warning' : 'success'" />
      <StatCard label="峰谷比" :value="ov.peakValleyRatio ?? 0" :tone="(ov.peakValleyRatio ?? 0) > 2.2 ? 'warning' : 'success'" />
    </div>

    <div class="energy-grid">
      <section class="panel">
        <div class="panel__head">
          <div class="panel__title">今日 24h 负荷曲线（按配电房）</div>
          <span class="energy-note">当前 {{ ov.nowKw ?? 0 }} kW / 在运容量 {{ ov.capacityKw ?? 0 }} kW</span>
        </div>
        <div ref="curveRef" style="height:300px"></div>
      </section>

      <section class="panel">
        <div class="panel__head"><div class="panel__title">峰平谷电量结构</div></div>
        <div class="split">
          <div class="split__bar">
            <span class="split__seg is-peak" :style="{ width: pct(ov.peakKwh) + '%' }"></span>
            <span class="split__seg is-flat" :style="{ width: pct(ov.flatKwh) + '%' }"></span>
            <span class="split__seg is-valley" :style="{ width: pct(ov.valleyKwh) + '%' }"></span>
          </div>
          <div class="split__rows">
            <div class="split__row">
              <span class="status-dot is-danger">峰段 · 8-12 / 17-21 时</span>
              <span class="split__v tnum">{{ ov.peakKwh ?? 0 }} kWh · {{ pct(ov.peakKwh) }}%</span>
            </div>
            <div class="split__row">
              <span class="status-dot is-primary">平段</span>
              <span class="split__v tnum">{{ ov.flatKwh ?? 0 }} kWh · {{ pct(ov.flatKwh) }}%</span>
            </div>
            <div class="split__row">
              <span class="status-dot is-success">谷段 · 0-8 时</span>
              <span class="split__v tnum">{{ ov.valleyKwh ?? 0 }} kWh · {{ pct(ov.valleyKwh) }}%</span>
            </div>
          </div>
          <p class="split__note">峰谷比 {{ ov.peakValleyRatio ?? 0 }}：晚峰越集中，需量电费越高；谷段占比反映夜间基载水平。</p>
        </div>
      </section>
    </div>

    <div class="energy-grid energy-grid--bottom">
      <section class="panel">
        <div class="panel__head">
          <div class="panel__title">主动预警</div>
          <span class="energy-note">规则引擎实时计算 · 越限即报，事找人</span>
        </div>
        <div v-if="alerts.length" class="alert-list">
          <div v-for="(a, i) in alerts" :key="i" class="alert-row">
            <span class="status-dot" :class="alertTone(a.level)">{{ a.type }}</span>
            <span v-if="a.deviceName" class="alert-dev">{{ a.deviceName }}</span>
            <span class="alert-detail">{{ a.detail }}</span>
            <span class="alert-sug">建议：{{ a.suggestion }}</span>
          </div>
        </div>
        <div v-else class="empty-note">当前无越限预警，全站运行正常</div>
      </section>

      <section class="panel">
        <div class="panel__head">
          <div class="panel__title">节能建议</div>
          <span class="energy-note">规则引擎依据实测指标生成</span>
        </div>
        <div class="tip-list">
          <div v-for="(s, i) in (ov.suggestions || [])" :key="i" class="tip-row">
            <div class="tip-row__head">
              <span class="tip-idx tnum">{{ String(i + 1).padStart(2, '0') }}</span>
              <span class="tip-title">{{ s.title }}</span>
              <span v-if="s.benefit" class="tip-benefit">{{ s.benefit }}</span>
            </div>
            <div class="tip-detail">{{ s.detail }}</div>
          </div>
        </div>
      </section>
    </div>

    <p class="model-note">
      数据说明：{{ ov.dataQuality || '正在读取数据来源与质量状态' }}；
      碳排折算因子 {{ ov.gridFactor ?? 0.5566 }} kgCO₂/kWh 仅用于估算，数据来源与完整率必须先核对。
    </p>

    <el-dialog v-model="telemetryVisible" title="现场遥测接入与数据质量" width="620px">
      <div class="telemetry-stats">
        <span>有效记录 <b>{{ telemetryStatus.total ?? 0 }}</b></span>
        <span>网关直采 <b>{{ telemetryStatus.field ?? 0 }}</b></span>
        <span>确认导入 <b>{{ telemetryStatus.imported ?? 0 }}</b></span>
        <span>质量隔离 <b>{{ telemetryStatus.suspect ?? 0 }}</b></span>
      </div>
      <el-alert type="info" :closable="false" title="CSV 字段：deviceId, roomCode, metric, value, unit, collectedAt, sequenceNo。支持 ACTIVE_POWER、TEMPERATURE、HUMIDITY、VOLTAGE、CURRENT、ENERGY。采集时间使用 ISO 格式。" />
      <el-form label-position="top" style="margin-top:16px">
        <el-form-item label="数据来源标识（网关编号 / 经核验的文件来源）" required>
          <el-input v-model="sourceRef" placeholder="如 PD01-GW-001 或 后勤2026年10月抄表记录" />
        </el-form-item>
        <el-form-item label="CSV 文件（≤2MB，内容必须来自真实采集或经现场人员确认）" required>
          <input type="file" accept=".csv,text/csv" @change="chooseCsv" />
        </el-form-item>
      </el-form>
      <div v-if="importResult" class="import-result">
        接收 {{ importResult.accepted }} 条 · 重复 {{ importResult.duplicates }} 条 · 隔离 {{ importResult.rejected }} 条
        <div v-for="error in importResult.errors || []" :key="error" class="import-error">{{ error }}</div>
      </div>
      <template #footer>
        <el-button @click="telemetryVisible = false">关闭</el-button>
        <el-button type="primary" :loading="importing" @click="submitTelemetry">校验并导入</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="historyVisible" title="真实历史电量核算" width="820px">
      <el-alert type="info" :closable="false" show-icon
                title="只读取 FIELD/IMPORT 真实遥测：优先电表累计值，缺累计值时才用功率积分；断点不插值，演示模型数据绝不混入。"
                description="覆盖率不足 95%、缺少起点基线、电表清零或读数不足时，系统会标记为不可用于结算，而不是给一个看似精确的数。" />
      <div class="history-filter">
        <el-date-picker v-model="historyRange" type="datetimerange" value-format="YYYY-MM-DDTHH:mm:ss"
                        start-placeholder="开始时间" end-placeholder="结束时间" style="width:360px" />
        <el-select v-model="historyDeviceId" clearable placeholder="全部设备/测点" style="width:220px">
          <el-option v-for="d in historyDevices" :key="d.id" :label="`${d.deviceName} · ${d.deviceCode}`" :value="d.id" />
        </el-select>
        <el-button type="primary" :loading="historyLoading" @click="loadHistory">核算</el-button>
      </div>

      <template v-if="historyResult">
        <div class="history-summary">
          <div><span>真实电量</span><b>{{ historyResult.energyKwh }} kWh</b></div>
          <div><span>碳排折算</span><b>{{ historyResult.carbonKg }} kg</b></div>
          <div><span>计量方式</span><b>{{ methodLabel(historyResult.method) }}</b></div>
          <div><span>数据覆盖率</span><b>{{ historyResult.coveragePct }}%</b></div>
          <div>
            <span>结算可用性</span>
            <el-tag :type="historyResult.trustedForSettlement ? 'success' : 'warning'" effect="plain">
              {{ historyResult.trustedForSettlement ? '基线完整，可用于核对' : '不可直接用于结算' }}
            </el-tag>
          </div>
        </div>
        <div v-if="historyResult.warnings?.length" class="history-warnings">
          <p v-for="w in historyResult.warnings" :key="w">· {{ w }}</p>
        </div>
        <el-table :data="historyResult.points || []" size="small" stripe style="margin-top:12px">
          <el-table-column prop="point" label="测点" width="120" />
          <el-table-column label="方法" width="150">
            <template #default="{ row }">{{ methodLabel(row.method) }}</template>
          </el-table-column>
          <el-table-column prop="energyKwh" label="电量(kWh)" width="110" />
          <el-table-column prop="coveragePct" label="覆盖率(%)" width="100" />
          <el-table-column prop="samples" label="有效读数" width="90" />
          <el-table-column prop="gaps" label="断点" width="70" />
          <el-table-column prop="meterResets" label="清零/回退" width="90" />
          <el-table-column label="基线" width="110">
            <template #default="{ row }">
              <span :class="row.baselineMissing || !row.boundaryAligned ? 'is-warn' : 'is-ok'">
                {{ row.baselineMissing ? '缺失' : row.boundaryAligned ? '已对齐' : '边界偏移' }}
              </span>
            </template>
          </el-table-column>
        </el-table>
        <p class="history-policy">{{ historyResult.dataPolicy }} · 数据来源：{{ historyResult.dataSource }}</p>
      </template>
      <el-empty v-else description="选择时间后核算" />
    </el-dialog>
  </div>
</template>

<style scoped>
.energy-grid { display: grid; grid-template-columns: 1.7fr 1fr; gap: 16px; }
.energy-grid--bottom { grid-template-columns: 1.2fr 1fr; }
.energy-note { font-size: 11px; color: var(--text-subtle); }

.alert-list { display: flex; flex-direction: column; }
.alert-row {
  display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap;
  padding: 9px 0; border-bottom: 1px solid var(--border-soft);
  font-size: var(--fs-sm);
}
.alert-row:last-child { border-bottom: none; }
.alert-dev { font-weight: 600; color: var(--text-strong); }
.alert-detail { color: var(--text-muted); }
.alert-sug { flex: 1 1 100%; color: var(--text-subtle); font-size: var(--fs-xs); padding-left: 16px; }

.tip-list { display: flex; flex-direction: column; gap: 14px; }
.tip-row__head { display: flex; align-items: baseline; gap: 10px; }
.tip-idx { font-family: var(--font-mono); font-size: 11px; color: var(--accent-strong); font-weight: 600; }
.tip-title { font-size: var(--fs-sm); font-weight: 600; color: var(--text-strong); }
.tip-benefit { margin-left: auto; font-size: 11px; color: var(--success); }
.tip-detail { margin-top: 4px; font-size: var(--fs-xs); color: var(--text-muted); line-height: 1.7; padding-left: 24px; }

.model-note {
  margin: 0; font-size: 11px; color: var(--text-subtle); line-height: 1.7;
  border-top: 1px dashed var(--border); padding-top: 10px;
}
.data-provenance { margin:-6px 0 14px; color:var(--text-subtle); font-size:11px; line-height:1.6; }
.telemetry-stats { display:grid; grid-template-columns:repeat(4,1fr); gap:10px; margin-bottom:16px; }
.telemetry-stats span { padding:12px; background:var(--bg-soft); border:1px solid var(--border-soft); border-radius:6px; color:var(--text-subtle); font-size:12px; }
.telemetry-stats b { display:block; margin-top:5px; color:var(--text-strong); font-size:20px; }
.import-result { padding:12px; background:var(--bg-soft); font-size:12px; }
.import-error { margin-top:5px; color:var(--el-color-danger); }
.history-filter { display:flex; gap:8px; margin:14px 0 4px; flex-wrap:wrap; }
.history-summary { display:grid; grid-template-columns:repeat(5,minmax(0,1fr)); gap:8px; margin-top:12px; }
.history-summary > div { padding:10px 12px; background:var(--bg-soft); border:1px solid var(--border-soft); border-radius:5px; }
.history-summary span { display:block; font-size:11px; color:var(--text-subtle); }
.history-summary b { display:block; margin-top:4px; font-size:14px; color:var(--text-strong); }
.history-warnings { margin-top:10px; padding:8px 12px; background:#fbf7ef; border-left:2px solid #b0621c; }
.history-warnings p { margin:2px 0; font-size:11px; color:#7a5b34; line-height:1.6; }
.history-policy { margin:10px 0 0; font-size:11px; color:var(--text-subtle); line-height:1.7; }
.is-warn { color:var(--el-color-warning); font-weight:600; }
.is-ok { color:var(--el-color-success); font-weight:600; }
@media (max-width:1100px) { .history-summary { grid-template-columns:repeat(2,minmax(0,1fr)); } }

/* 峰平谷 100% 堆叠条 */
.split { display: flex; flex-direction: column; gap: 18px; padding-top: 8px; }
.split__bar {
  display: flex; height: 22px; border-radius: 6px; overflow: hidden;
  border: 1px solid var(--border);
}
.split__seg { display: block; height: 100%; }
.split__seg.is-peak { background: #b03a2c; }
.split__seg.is-flat { background: #b0621c; }
.split__seg.is-valley { background: #2e7d4f; }
.split__rows { display: flex; flex-direction: column; gap: 12px; }
.split__row { display: flex; align-items: center; justify-content: space-between; font-size: var(--fs-sm); }
.split__v { color: var(--text-strong); font-weight: 600; }
.split__note { margin: 0; font-size: 11px; color: var(--text-subtle); line-height: 1.7; }

@media (max-width: 1100px) {
  .energy-grid, .energy-grid--bottom { grid-template-columns: 1fr; }
}
</style>
