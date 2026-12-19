<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { auditApi, complianceApi, type AuditLogItem, type ComplianceItem } from '../api'
import PageHeader from '../components/PageHeader.vue'
import StatCard from '../components/StatCard.vue'
import { getAuth } from '../utils/auth'

const auth = getAuth()
const isAdmin = auth?.role === 'ADMIN'
const tab = ref(isAdmin ? 'audit' : 'compliance')

const EVENT_OPTIONS = [
  { label: '登录', value: 'LOGIN' },
  { label: '退出', value: 'LOGOUT' },
  { label: '查询', value: 'READ' },
  { label: '变更', value: 'WRITE' },
  { label: '安全事件', value: 'SECURITY' }
]
const EVENT_TAG: Record<string, string> = { LOGIN: 'info', LOGOUT: 'info', READ: 'success', WRITE: 'warning', SECURITY: 'danger' }

const auditLoading = ref(false)
const auditSummary = ref<Record<string, any>>({})
const auditRows = ref<AuditLogItem[]>([])
const auditTotal = ref(0)
const auditQuery = ref({ eventType: '', username: '', dateRange: [] as string[], pageNum: 1, pageSize: 20 })
const integrity = ref<Record<string, any> | null>(null)
const integrityLoading = ref(false)

const complianceLoading = ref(false)
const complianceSummary = ref<Record<string, any>>({})
const complianceRows = ref<ComplianceItem[]>([])
const complianceSource = ref('')
const dialogVisible = ref(false)
const submitting = ref(false)
const realUserForm = ref<Partial<ComplianceItem>>({
  sourceType: 'REAL_USER', title: '', requirement: '', sourceRef: '', systemResponse: '',
  confirmedBy: '', evidenceRef: '', owner: '', dueDate: '', status: 'OPEN'
})

const realUserCount = computed(() => Number(complianceSummary.value.realUser || 0))

async function loadAuditSummary() {
  if (!isAdmin) return
  try { auditSummary.value = await auditApi.summary() } catch { auditSummary.value = {} }
}

async function loadAudit() {
  if (!isAdmin) return
  auditLoading.value = true
  try {
    const params: Record<string, unknown> = {
      eventType: auditQuery.value.eventType || undefined,
      username: auditQuery.value.username || undefined,
      dateFrom: auditQuery.value.dateRange?.[0] || undefined,
      dateTo: auditQuery.value.dateRange?.[1] || undefined,
      pageNum: auditQuery.value.pageNum,
      pageSize: auditQuery.value.pageSize
    }
    const res = await auditApi.logs(params)
    auditRows.value = res.records || []
    auditTotal.value = res.total || 0
  } finally {
    auditLoading.value = false
  }
}

async function loadCompliance() {
  complianceLoading.value = true
  try {
    const [list, summary] = await Promise.all([
      complianceApi.list(complianceSource.value || undefined),
      complianceApi.summary()
    ])
    complianceRows.value = list || []
    complianceSummary.value = summary || {}
  } finally {
    complianceLoading.value = false
  }
}

function searchAudit() {
  auditQuery.value.pageNum = 1
  loadAudit()
}

async function checkIntegrity() {
  integrityLoading.value = true
  try {
    integrity.value = await auditApi.verify()
    if (integrity.value.valid) ElMessage.success(`哈希链完整，已校验 ${integrity.value.checked} 条`)
    else ElMessage.error(`检测到断链，首条位于 ID ${integrity.value.brokenAt}`)
  } finally {
    integrityLoading.value = false
  }
}

function openRealUserDialog() {
  realUserForm.value = {
    sourceType: 'REAL_USER', title: '', requirement: '', sourceRef: '', systemResponse: '',
    confirmedBy: '', evidenceRef: '', owner: '', dueDate: '', status: 'OPEN'
  }
  dialogVisible.value = true
}

async function submitRealUser() {
  const f = realUserForm.value
  if (!f.title?.trim() || !f.requirement?.trim() || !f.confirmedBy?.trim() || !f.evidenceRef?.trim()) {
    ElMessage.warning('提出事项、确认人和书面证据编号必须填写；不能把推测写成真实用户需求')
    return
  }
  submitting.value = true
  try {
    await complianceApi.create(f)
    ElMessage.success('已登记真实使用方合规需求')
    dialogVisible.value = false
    await loadCompliance()
  } finally {
    submitting.value = false
  }
}

function sourceLabel(v: string) {
  return v === 'REAL_USER' ? '真实用户提出' : v === 'PUBLIC_PROCUREMENT' ? '公开招标要求' : '公开法规推导'
}

function sourceTag(v: string) {
  return v === 'REAL_USER' ? 'danger' : 'info'
}

function statusLabel(v: string) {
  return ({ OPEN: '待处理', IN_PROGRESS: '处理中', SATISFIED: '已落实', ACCEPTED_RISK: '已批准接受风险' } as Record<string, string>)[v] || v
}

function statusTag(v: string) {
  return v === 'SATISFIED' ? 'success' : v === 'ACCEPTED_RISK' ? 'danger' : v === 'IN_PROGRESS' ? 'warning' : 'info'
}

function verifyLabel(v: string, sourceType: string) {
  if (sourceType === 'REAL_USER' && v === 'USER_CONFIRMED') return '使用方已确认'
  if (v === 'PUBLIC_DERIVED_PENDING_USER_CONFIRMATION') return '公开制度推导，待使用方确认'
  return v
}

onMounted(() => {
  if (isAdmin) { loadAuditSummary(); loadAudit() }
  loadCompliance()
})
</script>

<template>
  <div class="page">
    <PageHeader title="审计与合规" desc="不可篡改地记录谁在何时做了什么，并把公开制度要求与真实使用方要求分开举证">
      <el-tag v-if="isAdmin" effect="plain" type="success">审计只读 · 默认保留 {{ auditSummary.retentionDays || 365 }} 天</el-tag>
    </PageHeader>

    <el-tabs v-model="tab" class="governance-tabs">
      <el-tab-pane v-if="isAdmin" label="安全审计日志" name="audit">
        <section class="panel">
          <div class="stat-grid">
            <StatCard label="审计记录总数" :value="auditSummary.total || 0" unit="条" />
            <StatCard label="近 7 天" :value="auditSummary.last7Days || 0" unit="条" />
            <StatCard label="近 7 天安全事件" :value="auditSummary.securityEvents || 0" unit="条"
                      :tone="(auditSummary.securityEvents || 0) > 0 ? 'danger' : 'success'" />
            <StatCard label="近 7 天登录失败" :value="auditSummary.failedLogins || 0" unit="次"
                      :tone="(auditSummary.failedLogins || 0) > 0 ? 'warning' : 'success'" />
          </div>
          <p class="policy-note">
            记录登录、退出、查询、变更、越权与导入导出；密码、令牌和密钥已脱敏。日志只追加，业务侧不提供修改或删除接口。
            法定最低留存 180 天，本系统默认 365 天。
          </p>
          <div class="integrity-row">
            <el-button size="small" :loading="integrityLoading" @click="checkIntegrity">校验日志完整性</el-button>
            <el-tag v-if="integrity" :type="integrity.valid ? 'success' : 'danger'" effect="plain">
              {{ integrity.valid ? `哈希链完整 · ${integrity.checked} 条` : `断链于 ID ${integrity.brokenAt}` }}
            </el-tag>
            <span v-if="integrity" class="muted">{{ integrity.note }}</span>
          </div>
        </section>

        <section class="panel">
          <div class="panel__head">
            <div class="panel__title">日志明细</div>
            <div class="filter-row">
              <el-select v-model="auditQuery.eventType" clearable placeholder="全部事件" style="width:130px" @change="searchAudit">
                <el-option v-for="o in EVENT_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <el-input v-model="auditQuery.username" clearable placeholder="账号" style="width:150px" @keyup.enter="searchAudit" />
              <el-date-picker v-model="auditQuery.dateRange" type="daterange" value-format="YYYY-MM-DD"
                              start-placeholder="开始日期" end-placeholder="结束日期" style="width:240px" />
              <el-button type="primary" @click="searchAudit">查询</el-button>
              <el-button @click="loadAudit">刷新</el-button>
            </div>
          </div>
          <el-table v-loading="auditLoading" :data="auditRows" stripe size="small" class="audit-table">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="audit-detail">
                  <div><span>Trace</span><code>{{ row.traceId }}</code></div>
                  <div><span>查询串</span><code>{{ row.queryString || '—' }}</code></div>
                  <div><span>请求体</span><code>{{ row.requestBody || '—' }}</code></div>
                  <div><span>UA</span><code>{{ row.userAgent || '—' }}</code></div>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="createdAt" label="时间" width="170" />
            <el-table-column label="事件" width="92">
              <template #default="{ row }"><el-tag :type="EVENT_TAG[row.eventType] || 'info'" effect="light">{{ row.eventType }}</el-tag></template>
            </el-table-column>
            <el-table-column label="主体" width="130">
              <template #default="{ row }">{{ row.username || '匿名/未认证' }}<span v-if="row.role" class="muted"> · {{ row.role }}</span></template>
            </el-table-column>
            <el-table-column label="请求" min-width="260" show-overflow-tooltip>
              <template #default="{ row }"><code>{{ row.httpMethod }} {{ row.requestPath }}</code></template>
            </el-table-column>
            <el-table-column prop="clientIp" label="来源 IP" width="130" />
            <el-table-column label="结果" width="95">
              <template #default="{ row }">
                <span :class="row.success ? 'is-ok' : 'is-fail'">{{ row.statusCode }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="durationMs" label="耗时(ms)" width="92" />
          </el-table>
          <div class="pager">
            <el-pagination layout="total, prev, pager, next" :total="auditTotal"
                           :page-size="auditQuery.pageSize" :current-page="auditQuery.pageNum"
                           @current-change="(p: number) => { auditQuery.pageNum = p; loadAudit() }" />
          </div>
        </section>
      </el-tab-pane>

      <el-tab-pane label="合规需求登记" name="compliance">
        <section class="panel">
          <div class="stat-grid">
            <StatCard label="登记总数" :value="complianceSummary.total || 0" unit="项" />
            <StatCard label="公开制度推导" :value="complianceSummary.publicDerived || 0" unit="项" />
            <StatCard label="真实用户提出" :value="realUserCount" unit="项"
                      :tone="realUserCount > 0 ? 'success' : 'warning'" />
            <StatCard label="已落实" :value="complianceSummary.satisfied || 0" unit="项" />
          </div>
          <el-alert v-if="realUserCount === 0" type="warning" :closable="false" show-icon
                    title="当前没有真实使用方提出的合规需求"
                    description="这里如实显示 0。公开法规/招标推导项只作为设计依据，不计作真实用户需求；只有实际使用方书面提出、填写证据编号并确认后才计入。" />
          <p class="policy-note">{{ complianceSummary.realUserPolicy }}</p>
        </section>

        <section class="panel">
          <div class="panel__head">
            <div class="panel__title">需求台账与证据</div>
            <div class="filter-row">
              <el-select v-model="complianceSource" clearable placeholder="全部来源" style="width:170px" @change="loadCompliance">
                <el-option label="公开法规推导" value="PUBLIC_REGULATION" />
                <el-option label="公开招标要求" value="PUBLIC_PROCUREMENT" />
                <el-option label="真实用户提出" value="REAL_USER" />
              </el-select>
              <el-button v-if="isAdmin" type="primary" @click="openRealUserDialog">登记真实用户需求</el-button>
            </div>
          </div>
          <el-table v-loading="complianceLoading" :data="complianceRows" stripe size="small">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="compliance-detail">
                  <div><span>原始要求</span><p>{{ row.requirement }}</p></div>
                  <div><span>系统措施</span><p>{{ row.systemResponse || '尚未登记措施' }}</p></div>
                  <div><span>证据编号</span><p>{{ row.evidenceRef || '公开制度项不需要用户证据；真实用户项必填' }}</p></div>
                  <div v-if="row.sourceUrl"><span>来源</span><p><a :href="row.sourceUrl" target="_blank" rel="noopener">{{ row.sourceUrl }}</a></p></div>
                  <div><span>提出/确认</span><p>{{ row.proposedBy || '—' }} / {{ row.confirmedBy || '待使用方确认' }}</p></div>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="requirementNo" label="编号" width="170" />
            <el-table-column prop="title" label="合规事项" min-width="190" show-overflow-tooltip />
            <el-table-column label="来源" width="160">
              <template #default="{ row }"><el-tag :type="sourceTag(row.sourceType)" effect="plain">{{ sourceLabel(row.sourceType) }}</el-tag></template>
            </el-table-column>
            <el-table-column prop="sourceRef" label="依据" min-width="220" show-overflow-tooltip />
            <el-table-column label="状态" width="115">
              <template #default="{ row }"><el-tag :type="statusTag(row.status)" effect="light">{{ statusLabel(row.status) }}</el-tag></template>
            </el-table-column>
            <el-table-column label="举证状态" min-width="210">
              <template #default="{ row }"><span :class="row.verificationStatus === 'USER_CONFIRMED' ? 'is-ok' : 'muted'">{{ verifyLabel(row.verificationStatus, row.sourceType) }}</span></template>
            </el-table-column>
          </el-table>
        </section>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="dialogVisible" title="登记真实使用方合规需求" width="620px">
      <el-alert type="warning" :closable="false" show-icon
                title="只登记实际使用方已经书面提出或会议确认的事项，不得代填、推测或把公开制度伪装成用户意见。" />
      <el-form label-position="top" style="margin-top:14px">
        <el-form-item label="提出事项" required><el-input v-model="realUserForm.title" maxlength="200" /></el-form-item>
        <el-form-item label="实际要求" required><el-input v-model="realUserForm.requirement" type="textarea" :rows="3" maxlength="1500" /></el-form-item>
        <div class="form-grid">
          <el-form-item label="提出单位/人员"><el-input v-model="realUserForm.sourceRef" placeholder="单位、部门、姓名" /></el-form-item>
          <el-form-item label="使用方确认人" required><el-input v-model="realUserForm.confirmedBy" placeholder="真实姓名" /></el-form-item>
          <el-form-item label="书面证据编号" required><el-input v-model="realUserForm.evidenceRef" placeholder="会议纪要/邮件/需求单归档号" /></el-form-item>
          <el-form-item label="责任人"><el-input v-model="realUserForm.owner" /></el-form-item>
          <el-form-item label="计划完成日期"><el-date-picker v-model="realUserForm.dueDate" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="拟采取的 system response"><el-input v-model="realUserForm.systemResponse" type="textarea" :rows="2" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitRealUser">确认登记</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.governance-tabs { margin-top: -4px; }
.stat-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.policy-note { margin: 14px 0 0; font-size: 11px; color: var(--text-subtle); line-height: 1.7; }
.integrity-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 10px; font-size: 11px; }
.filter-row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.audit-table { margin-top: 12px; }
.audit-detail, .compliance-detail { padding: 8px 20px 12px; font-size: 12px; line-height: 1.7; color: var(--text-subtle); }
.audit-detail > div { display: grid; grid-template-columns: 64px 1fr; gap: 8px; }
.audit-detail code { color: var(--text-strong); white-space: pre-wrap; word-break: break-all; }
.compliance-detail > div { margin-bottom: 8px; }
.compliance-detail span { color: var(--text-subtle); }
.compliance-detail p { margin: 3px 0 0; color: var(--text-strong); }
.muted { color: var(--text-subtle); font-weight: 400; }
.is-ok { color: var(--el-color-success); font-weight: 600; }
.is-fail { color: var(--el-color-danger); font-weight: 600; }
.pager { display: flex; justify-content: flex-end; margin-top: 12px; }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 0 14px; }
@media (max-width: 1100px) {
  .stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .filter-row > * { max-width: 100%; }
  .form-grid { grid-template-columns: 1fr; }
}
</style>