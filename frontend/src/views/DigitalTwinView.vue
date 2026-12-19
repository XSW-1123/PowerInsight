<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { envApi, predictiveApi, type HealthPortrait, type HealthPortraitResult } from '../api'
import PageHeader from '../components/PageHeader.vue'

const router = useRouter()
const loading = ref(false)
const data = ref<HealthPortraitResult | null>(null)
const detail = ref<HealthPortrait | null>(null)
const drawer = ref(false)
const envRooms = ref<Record<string, any>[]>([])
const envDataSource = ref('SIMULATION')
const linkage = ref<{ rules: Record<string, any>[]; events: Record<string, any>[] }>({ rules: [], events: [] })
let timer: number | undefined

const TYPE_CN: Record<string, string> = { TRANSFORMER: '变压器', SWITCHGEAR: '开关柜', METER: '计量表', CABINET: '配电柜' }
const TREND_TEXT: Record<string, string> = { DECLINING: '快速劣化', SLOW_DECLINE: '缓慢下滑', STABLE: '平稳' }
const RISK_CN: Record<string, string> = { CRITICAL: '紧急', HIGH: '高风险', MEDIUM: '关注', LOW: '平稳' }

const portraits = computed(() => data.value?.portraits || [])
const rooms = computed(() => {
  const groups = new Map<string, HealthPortrait[]>()
  for (const p of portraits.value) {
    const room = p.roomCode || '未分组'
    if (!groups.has(room)) groups.set(room, [])
    groups.get(room)!.push(p)
  }
  return [...groups.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([room, list]) => ({ room, list }))
})

const onlineRate = computed(() => {
  const total = portraits.value.length
  if (!total) return 0
  const online = portraits.value.filter(p => p.status === 'RUNNING').length
  return Math.round((online * 1000) / total) / 10
})
const riskCount = computed(() => (data.value?.byRisk?.CRITICAL ?? 0) + (data.value?.byRisk?.HIGH ?? 0))

/** roomCode → 环境实时状态（驱动每个房间区块的环境条） */
const envByRoom = computed(() => {
  const map: Record<string, any> = {}
  for (const r of envRooms.value) map[r.room] = r
  return map
})

function statusTone(p: HealthPortrait): 'success' | 'warning' | 'danger' | 'primary' {
  if (p.status !== 'RUNNING') return 'danger'
  if (p.riskLevel === 'CRITICAL' || p.riskLevel === 'HIGH') return 'danger'
  if (p.riskLevel === 'MEDIUM' || p.trend !== 'STABLE') return 'warning'
  return 'success'
}
function windowText(p: HealthPortrait): string {
  if (p.healthScore < 70) return '已低于预警线'
  if (p.projectedDaysToWarning == null) return '速率平缓'
  return `约 ${p.projectedDaysToWarning} 天`
}

async function load(silent = false) {
  if (!silent) loading.value = true
  try {
    const [hp, env, link] = await Promise.all([
      predictiveApi.healthPortrait(),
      envApi.status().catch(() => null),
      envApi.linkage().catch(() => null)
    ])
    data.value = hp
    if (env) {
      envRooms.value = env.rooms || []
      envDataSource.value = env.dataSource || 'SIMULATION'
    }
    if (link) linkage.value = link
  } catch {
    if (!silent) ElMessage.error('数字孪生数据加载失败')
  } finally {
    loading.value = false
  }
}

function openDetail(p: HealthPortrait) {
  detail.value = p
  drawer.value = true
}

/** 一键调度：携带巡检指令跳转工作台，复用跨页指令交接机制。 */
function dispatch(p: HealthPortrait) {
  localStorage.setItem('pi-pending-cmd', `巡检 ${p.deviceName}`)
  router.push('/chat')
}
function inspectAll() {
  localStorage.setItem('pi-pending-cmd', '巡检全部设备')
  router.push('/chat')
}

function syncPolling() {
  const run = !document.hidden
  if (run && !timer) {
    timer = window.setInterval(() => load(true), 30000)
  } else if (!run && timer) {
    window.clearInterval(timer)
    timer = undefined
  }
}
function onVisibility() { syncPolling() }

onMounted(() => { load(); syncPolling(); document.addEventListener('visibilitychange', onVisibility) })
onBeforeUnmount(() => { if (timer) window.clearInterval(timer); document.removeEventListener('visibilitychange', onVisibility) })
</script>

<template>
  <div class="page" v-loading="loading">
    <PageHeader title="数字孪生驾驶舱" desc="设备健康画像与动环策略仿真，点击设备查看风险依据并调度巡检">
      <el-tag :type="envDataSource === 'SIMULATION' ? 'warning' : 'success'" effect="plain">
        {{ envDataSource === 'SIMULATION' ? '演示遥测 · 未接入现场控制' : '部分真实遥测 · 未接入现场控制' }}
      </el-tag>
      <el-button type="primary" @click="inspectAll">一键 AI 全站巡检</el-button>
    </PageHeader>

    <section class="twin-metrics">
      <div class="tmetric"><span class="tmetric__label">在线率</span><span class="tmetric__value tnum">{{ onlineRate }}<i>%</i></span></div>
      <div class="tmetric"><span class="tmetric__label">平均健康度</span><span class="tmetric__value tnum">{{ data?.avgHealthScore ?? 0 }}</span></div>
      <div class="tmetric is-risk"><span class="tmetric__label">高/紧急风险</span><span class="tmetric__value tnum">{{ riskCount }}</span></div>
      <div class="tmetric"><span class="tmetric__label">在册设备</span><span class="tmetric__value tnum">{{ data?.total ?? 0 }}</span></div>
      <div class="tmetric"><span class="tmetric__label">数据时点</span><span class="tmetric__value tmetric__time">{{ (data?.generatedAt || '—').toString().slice(11, 19) || '—' }}</span></div>
    </section>

    <section v-for="room in rooms" :key="room.room" class="panel twin-room">
      <div class="panel__head">
        <div class="panel__title">配电房 {{ room.room }}</div>
        <span class="text-subtle" style="font-size:12px">{{ room.list.length }} 台设备</span>
      </div>
      <!-- 动环条：温度/湿度/烟感/水浸/门禁 + 联动设备状态 -->
      <div v-if="envByRoom[room.room]" class="env-strip">
        <span class="env-source">{{ envByRoom[room.room].dataSource === 'SIMULATION' ? '模型演示' : '真实/导入' }}</span>
        <span class="env-item" :class="{ 'is-alarm': envByRoom[room.room].tempAlarm }">
          <span class="env-item__k">温度</span>
          <b class="tnum">{{ envByRoom[room.room].temp }}℃</b>
        </span>
        <span class="env-item" :class="{ 'is-alarm': envByRoom[room.room].humidityAlarm }">
          <span class="env-item__k">湿度</span>
          <b class="tnum">{{ envByRoom[room.room].humidity }}%RH</b>
        </span>
        <span class="env-item"><span class="env-item__k">烟感</span><b>{{ envByRoom[room.room].smoke === 'NORMAL' ? '正常' : '报警' }}</b></span>
        <span class="env-item"><span class="env-item__k">水浸</span><b>{{ envByRoom[room.room].water === 'NORMAL' ? '正常' : '越限' }}</b></span>
        <span class="env-item"><span class="env-item__k">门禁</span><b>{{ envByRoom[room.room].door === 'CLOSED' ? '关闭' : '开启' }}</b></span>
        <span class="env-item env-item--link" :class="{ 'is-on': envByRoom[room.room].fanOn }">
          <span class="env-item__k">风机</span><b>{{ envByRoom[room.room].fanOn ? '运行' : '待机' }}</b>
        </span>
        <span class="env-item env-item--link" :class="{ 'is-on': envByRoom[room.room].dehumidifierOn }">
          <span class="env-item__k">除湿机</span><b>{{ envByRoom[room.room].dehumidifierOn ? '运行' : '待机' }}</b>
        </span>
      </div>
      <div class="twin-grid">
        <div v-for="p in room.list" :key="p.deviceId" class="tnode" :class="`is-${statusTone(p)}`" @click="openDetail(p)">
          <div class="tnode__head">
            <span class="tnode__dot"></span>
            <span class="tnode__type">{{ TYPE_CN[p.deviceType || ''] || p.deviceType }}</span>
            <span class="tnode__risk">{{ RISK_CN[p.riskLevel] || p.riskLevel }}</span>
          </div>
          <div class="tnode__name">{{ p.deviceName }}</div>
          <div class="tnode__code mono">{{ p.deviceCode }}</div>
          <div class="tnode__health">
            <span class="tnode__score tnum">{{ p.healthScore }}</span>
            <span class="tnode__trend" :class="{ down: p.trend !== 'STABLE' }">{{ TREND_TEXT[p.trend] || p.trend }}</span>
          </div>
          <div class="tnode__window text-subtle">剩余窗口 {{ windowText(p) }}</div>
          <span v-if="p.riskLevel === 'CRITICAL' || p.riskLevel === 'HIGH'" class="tnode__pulse"></span>
        </div>
      </div>
    </section>

    <!-- 环境联动策略：越限即动，今日自动执行日志 -->
    <section v-if="linkage.rules.length" class="panel">
      <div class="panel__head">
        <div class="panel__title">环境联动策略</div>
        <span class="text-subtle" style="font-size:12px">策略仿真 · 未接入控制设备</span>
      </div>
      <div class="link-grid">
        <div v-for="r in linkage.rules" :key="r.name" class="link-card" :class="{ 'is-active': r.triggersToday > 0 }">
          <div class="link-card__head">
            <span class="link-card__name">{{ r.name }}</span>
            <span class="link-card__count tnum">{{ r.triggersToday > 0 ? `今日触发 ${r.triggersToday} 次` : '待命' }}</span>
          </div>
          <div class="link-card__rule">{{ r.condition }} → {{ r.action }}</div>
        </div>
      </div>
      <div v-if="linkage.events.length" class="link-log">
        <div class="dblock__title" style="margin-bottom:6px">今日联动日志</div>
        <div v-for="(e, i) in linkage.events" :key="i" class="link-log__row">
          <span class="mono tnum">{{ e.time }}</span>
          <span class="link-log__room">{{ e.room }}</span>
          <span class="text-muted">{{ e.content }}</span>
        </div>
      </div>
    </section>

    <el-drawer v-model="drawer" :title="detail?.deviceName" size="440px" destroy-on-close>
      <template v-if="detail">
        <div class="dhead">
          <div class="dhead__score">
            <span class="dhead__num tnum">{{ detail.healthScore }}</span>
            <span class="dhead__unit">健康度</span>
          </div>
          <div class="dhead__meta">
            <div>{{ detail.deviceCode }}</div>
            <div class="text-subtle">{{ TYPE_CN[detail.deviceType || ''] || detail.deviceType }} · 配电房 {{ detail.roomCode }}</div>
            <el-tag :type="statusTone(detail) === 'danger' ? 'danger' : statusTone(detail) === 'warning' ? 'warning' : 'success'" effect="light" style="margin-top:6px">
              {{ RISK_CN[detail.riskLevel] }} · {{ TREND_TEXT[detail.trend] }}
            </el-tag>
          </div>
        </div>

        <div class="dblock">
          <div class="dblock__title">劣化预测</div>
          <div class="drow"><span>劣化速率</span><b class="tnum">{{ detail.declinePerMonth }} 点/月</b></div>
          <div class="drow"><span>剩余安全窗口</span><b class="tnum">{{ windowText(detail) }}</b></div>
          <div class="drow"><span>历史缺陷</span><b class="tnum">{{ detail.defectCount }} 项（近30天 {{ detail.defectsRecent30d }}）</b></div>
          <div class="drow"><span>模型置信度</span><b class="tnum">{{ detail.confidence }}</b></div>
        </div>

        <div v-if="detail.factors?.length" class="dblock">
          <div class="dblock__title">劣化归因</div>
          <div v-for="(f, i) in detail.factors" :key="i" class="dfactor">
            <span class="dfactor__type">{{ f.defectType }}</span>
            <el-tag size="small" :type="f.defectLevel === 'CRITICAL' ? 'danger' : f.defectLevel === 'SERIOUS' ? 'warning' : 'info'" effect="plain">{{ f.defectLevel }}</el-tag>
            <span class="text-subtle" style="font-size:11px">{{ f.daysAgo }} 天前 · 扣分 {{ f.impact }}</span>
          </div>
        </div>

        <div class="dblock">
          <div class="dblock__title">维护建议</div>
          <ul class="dsuggests">
            <li v-for="(s, i) in detail.suggestions" :key="i">{{ s }}</li>
          </ul>
        </div>

        <div class="dactions">
          <el-button type="primary" @click="dispatch(detail)">一键巡检该设备</el-button>
          <el-button @click="router.push('/device')">查看台账</el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.twin-metrics { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 12px; }
.tmetric { border: 1px solid var(--border); border-radius: var(--radius); padding: 14px; background: var(--bg-surface); }
.tmetric__label { font-size: 12px; color: var(--text-muted); }
.tmetric__value { display: block; font-size: 26px; font-weight: 700; color: var(--text-strong); margin-top: 4px; }
.tmetric__value i { font-size: 14px; font-style: normal; color: var(--text-subtle); }
.tmetric.is-risk .tmetric__value { color: var(--danger); }
.tmetric__time { font-size: 20px; }

.twin-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 12px; }
.tnode {
  position: relative;
  border: 1px solid var(--border); border-radius: var(--radius);
  padding: 12px; background: var(--bg-surface); cursor: pointer;
  transition: transform .12s ease, box-shadow .12s ease, border-color .12s ease;
}
.tnode:hover { transform: translateY(-2px); box-shadow: var(--shadow-md); border-color: var(--border-strong); }
.tnode__head { display: flex; align-items: center; gap: 6px; }
.tnode__dot { width: 9px; height: 9px; border-radius: 50%; background: var(--success); animation: twin-breath 2.4s ease-in-out infinite; }
.tnode.is-warning .tnode__dot { background: var(--warning); }
.tnode.is-danger .tnode__dot { background: var(--danger); }
.tnode__type { font-size: 11px; color: var(--text-subtle); margin-left: auto; }
.tnode__risk { font-size: 11px; font-weight: 600; color: var(--text-muted); }
.tnode.is-warning .tnode__risk { color: var(--warning); }
.tnode.is-danger .tnode__risk { color: var(--danger); }
.tnode__name { font-size: 14px; font-weight: 600; color: var(--text-strong); margin-top: 8px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.tnode__code { font-size: 11px; color: var(--text-subtle); margin-top: 2px; }
.tnode__health { display: flex; align-items: baseline; gap: 8px; margin-top: 8px; }
.tnode__score { font-size: 26px; font-weight: 700; color: var(--text-strong); }
.tnode.is-warning .tnode__score { color: var(--warning); }
.tnode.is-danger .tnode__score { color: var(--danger); }
.tnode__trend { font-size: 11px; color: var(--success); }
.tnode__trend.down { color: var(--warning); }
.tnode__window { font-size: 11px; margin-top: 4px; }

/* 高/紧急风险：脉冲光环，模拟虚实联动的实时告警 */
.tnode__pulse { position: absolute; top: 10px; right: 10px; width: 10px; height: 10px; border-radius: 50%; }
.tnode__pulse::before { content: ''; position: absolute; inset: 0; border-radius: 50%; background: var(--danger); }
.tnode__pulse::after { content: ''; position: absolute; inset: 0; border-radius: 50%; border: 2px solid var(--danger); animation: twin-pulse 1.6s ease-out infinite; }

@keyframes twin-breath { 0%, 100% { opacity: 1; } 50% { opacity: .35; } }
@keyframes twin-pulse { 0% { transform: scale(1); opacity: .9; } 100% { transform: scale(2.6); opacity: 0; } }

/* 动环条：发丝线分隔的小型遥测读数 */
.env-strip {
  display: flex; flex-wrap: wrap; gap: 8px 22px;
  padding: 10px 12px; margin-bottom: 14px;
  background: var(--bg-subtle); border: 1px solid var(--border-soft);
  border-radius: var(--radius);
}
.env-item { display: inline-flex; align-items: baseline; gap: 6px; font-size: 12px; }
.env-item__k { color: var(--text-subtle); font-size: 11px; }
.env-item b { font-weight: 600; color: var(--text-strong); }
.env-item.is-alarm b { color: var(--danger); }
.env-item--link b { color: var(--text-subtle); }
.env-item--link.is-on b { color: var(--success); }

/* 联动策略卡片 */
.link-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: 12px; }
.link-card {
  border: 1px solid var(--border); border-radius: var(--radius);
  padding: 10px 12px; background: var(--bg-surface);
}
.link-card.is-active { border-color: var(--accent-line); background: var(--accent-soft); }
.link-card__head { display: flex; align-items: center; justify-content: space-between; }
.link-card__name { font-size: 13px; font-weight: 600; color: var(--text-strong); }
.link-card__count { font-size: 11px; color: var(--text-subtle); }
.link-card.is-active .link-card__count { color: var(--accent-strong); }
.link-card__rule { margin-top: 5px; font-size: 11px; color: var(--text-muted); }

.link-log { margin-top: 14px; border-top: 1px dashed var(--border); padding-top: 10px; }
.link-log__row { display: flex; gap: 10px; align-items: baseline; font-size: 12px; padding: 3px 0; }
.link-log__room { color: var(--accent-strong); font-weight: 500; }

.dhead { display: flex; gap: 18px; align-items: center; padding-bottom: 12px; border-bottom: 1px solid var(--border); }
.dhead__num { font-size: 44px; font-weight: 700; color: var(--text-strong); }
.dhead__unit { font-size: 12px; color: var(--text-subtle); display: block; text-align: center; }
.dhead__meta { font-size: 13px; color: var(--text); }
.dblock { margin-top: 14px; }
.dblock__title { font-size: 12px; font-weight: 600; color: var(--text-strong); margin-bottom: 8px; }
.drow { display: flex; justify-content: space-between; font-size: 13px; color: var(--text-muted); padding: 3px 0; }
.drow b { color: var(--text-strong); }
.dfactor { display: flex; align-items: center; gap: 8px; font-size: 12px; padding: 3px 0; }
.dfactor__type { color: var(--text); }
.dsuggests { margin: 0; padding-left: 18px; font-size: 13px; color: var(--text-muted); line-height: 1.9; }
.dactions { margin-top: 18px; display: flex; gap: 10px; }

@media (max-width: 1100px) {
  .twin-metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .twin-grid { grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); }
}
</style>