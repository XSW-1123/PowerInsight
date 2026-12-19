<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { shiftApi, type ShiftHandoverItem } from '../api'
import PageHeader from '../components/PageHeader.vue'
import StatCard from '../components/StatCard.vue'
import { getAuth } from '../utils/auth'

const auth = getAuth()
const loading = ref(false)
const today = ref<Record<string, any>>({})
const handovers = ref<ShiftHandoverItem[]>([])
const form = ref({ incomingName: '', summary: '', pendingItems: '', safetyTools: '' })

function buildDefaultSummary() {
  const t = today.value
  return `本班巡视 ${t.inspections?.length ?? 0} 次，当日新增缺陷 ${t.defectsToday?.length ?? 0} 项，`
    + `闭环缺陷 ${t.defectsClosedToday ?? 0} 项，新增工单 ${t.ordersCreatedToday ?? 0} 张，`
    + `未闭环工单 ${t.ordersOpen ?? 0} 张，未终结工作票/操作票 ${t.openTickets?.length ?? 0} 张。`
}

function buildPending() {
  const defects = (today.value.openDefects || []).map((d: any) =>
    `缺陷 ${d.defectNo} ${d.description}${d.slaOverdue ? '【SLA 已超期】' : ''}`)
  const orders = (today.value.openOrders || []).map((o: any) =>
    `工单 ${o.orderNo} ${o.title}（${o.assignee || '待派发'}）${o.slaOverdue ? '【响应超期】' : ''}`)
  const tickets = (today.value.openTickets || []).map((t: any) =>
    `${t.ticketType === 'OPERATION' ? '操作票' : '工作票'} ${t.ticketNo} ${t.title}（${t.status}）`)
  return [...defects, ...orders, ...tickets].join('\n')
}

function regenerate() {
  form.value.summary = buildDefaultSummary()
  form.value.pendingItems = buildPending()
  ElMessage.success('已按当前缺陷、工单与票面重新生成交接内容')
}

async function load() {
  loading.value = true
  try {
    const [t, hs] = await Promise.all([shiftApi.today(), shiftApi.handovers()])
    today.value = t
    handovers.value = hs || []
    if (!form.value.summary) form.value.summary = buildDefaultSummary()
    if (!form.value.pendingItems) form.value.pendingItems = buildPending()
  } finally {
    loading.value = false
  }
}

async function create() {
  if (!form.value.incomingName.trim() || !form.value.summary.trim()) {
    ElMessage.warning('请填写接班人和交接内容')
    return
  }
  await shiftApi.createHandover(form.value)
  ElMessage.success('交接已发起，待接班人用本人账号签认')
  form.value = { incomingName: '', summary: '', pendingItems: '', safetyTools: '' }
  await load()
}

async function accept(row: ShiftHandoverItem) {
  await shiftApi.acceptHandover(row.id)
  ElMessage.success('已签认，本班交接生效')
  await load()
}

function canAccept(row: ShiftHandoverItem) {
  return row.status === 'PENDING_INCOMING' && auth?.realName === row.incomingName
}

function statusLabel(v: string) {
  return v === 'SIGNED' ? '双方已签认' : '待接班人签认'
}

onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <PageHeader title="交接班双签" desc="运行摘要 + 遗留缺陷/工单 + 安全工器具与钥匙清点；接班人必须本人账号签认">
      <el-button @click="load">刷新</el-button>
    </PageHeader>

    <section class="panel">
      <div class="stat-grid">
        <StatCard label="当日巡视" :value="today.inspections?.length || 0" unit="次" />
        <StatCard label="当日新增缺陷" :value="today.defectsToday?.length || 0" unit="项"
                  :tone="(today.defectsToday?.length || 0) > 0 ? 'warning' : 'success'" />
        <StatCard label="SLA 超期" :value="today.slaOverdueCount || 0" unit="项"
                  :tone="(today.slaOverdueCount || 0) > 0 ? 'danger' : 'success'" />
        <StatCard label="未闭环工单" :value="today.ordersOpen || 0" unit="张" />
        <StatCard label="未终结票面" :value="today.openTickets?.length || 0" unit="张"
                  :tone="(today.openTickets?.length || 0) > 0 ? 'warning' : 'success'" />
      </div>
    </section>

    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">交班发起</div>
        <el-button link @click="regenerate">按当前业务重新生成</el-button>
      </div>
      <el-alert type="warning" :closable="false" show-icon
                title="交班人与接班人必须不同；发起后仅接班人本人账号可以签认，系统不接受单人代签。" />
      <el-alert type="info" :closable="false" show-icon class="point-alert"
                title="交接时须逐项点交未闭环缺陷、未闭环工单和未终结工作票/操作票，不能只写概况。" />
      <el-form label-position="top" class="handover-form">
        <el-form-item label="交班人"><el-input :model-value="auth?.realName" disabled /></el-form-item>
        <el-form-item label="接班人姓名" required>
          <el-input v-model="form.incomingName" placeholder="接班值班人员真实姓名" />
        </el-form-item>
        <el-form-item label="本班运行摘要" required>
          <el-input v-model="form.summary" type="textarea" :rows="3" />
        </el-form-item>
        <el-form-item label="遗留缺陷/未完成操作/工作票">
          <el-input v-model="form.pendingItems" type="textarea" :rows="4" />
        </el-form-item>
        <el-form-item label="安全工器具、钥匙、备件交接">
          <el-input v-model="form.safetyTools" type="textarea" :rows="3"
                    placeholder="例：绝缘手套 2 副、接地线 3 组、钥匙 5 把，试验有效期至..." />
        </el-form-item>
      </el-form>
      <el-button type="primary" @click="create">发起交接</el-button>
    </section>

    <section class="panel">
      <div class="panel__head"><div class="panel__title">今日交接记录</div></div>
      <el-empty v-if="!handovers.length" description="今日尚无交接记录" />
      <div v-for="h in handovers" :key="h.id" class="handover-card">
        <div class="handover-card__head">
          <span class="mono">{{ h.handoverNo }}</span>
          <el-tag :type="h.status === 'SIGNED' ? 'success' : 'warning'" effect="plain">{{ statusLabel(h.status) }}</el-tag>
          <span class="muted">{{ h.outgoingName }} → {{ h.incomingName }}</span>
          <span class="muted">{{ h.createTime }}</span>
        </div>
        <p>{{ h.summary }}</p>
        <p v-if="h.pendingItems" class="muted">遗留：{{ h.pendingItems }}</p>
        <p v-if="h.safetyTools" class="muted">工器具：{{ h.safetyTools }}</p>
        <el-button v-if="canAccept(h)" type="primary" plain @click="accept(h)">作为接班人签认</el-button>
        <span v-else-if="h.status === 'SIGNED'" class="muted">签认时间：{{ h.signedAt }}</span>
        <span v-else class="muted">等待 {{ h.incomingName }} 本人登录后签认</span>
      </div>
    </section>
  </div>
</template>

<style scoped>
.stat-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 12px; }
.point-alert { margin-top: 8px; }
.handover-form { margin-top: 14px; display: grid; grid-template-columns: 1fr 1fr; gap: 0 16px; }
.handover-form :deep(.el-form-item:nth-child(2)) { grid-row: span 1; }
.handover-card { padding: 14px 0; border-bottom: 1px solid var(--border-soft); font-size: 12px; }
.handover-card:last-child { border-bottom: none; }
.handover-card__head { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.handover-card p { margin: 8px 0 0; line-height: 1.7; color: var(--text-strong); }
.muted { color: var(--text-subtle); }
@media (max-width: 900px) {
  .stat-grid { grid-template-columns: 1fr 1fr; }
  .handover-form { grid-template-columns: 1fr 1fr; }
}
</style>