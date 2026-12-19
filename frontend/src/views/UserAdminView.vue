<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { userApi, type AdminUserItem, type UserPageResult } from '../api'

const ROLE_LABEL: Record<string, string> = { ADMIN: '系统管理员', INSPECTOR: '巡检员', REPAIRER: '维修员' }
const STATUS_LABEL: Record<string, string> = { ACTIVE: '正常在用', PENDING: '待审批', REJECTED: '已驳回', DISABLED: '已停用' }
const loading = ref(false)
const actionLoading = ref(false)
const data = ref<UserPageResult | null>(null)
const rows = computed(() => data.value?.records || [])
const total = computed(() => Number(data.value?.total || 0))
const summary = reactive({ pending: 0, active: 0, disabled: 0 })
const query = reactive({ keyword: '', status: '', role: '', pageNum: 1, pageSize: 10 })

const approveVisible = ref(false)
const approveTarget = ref<AdminUserItem | null>(null)
const approveForm = reactive({ role: 'INSPECTOR', orgName: '', department: '' })
const roleVisible = ref(false)
const roleTarget = ref<AdminUserItem | null>(null)
const roleValue = ref('INSPECTOR')
const resetVisible = ref(false)
const resetTarget = ref<AdminUserItem | null>(null)
const resetInfo = ref<{ temporaryPassword: string; message: string } | null>(null)
const resetLoading = ref(false)
const detailVisible = ref(false)
const detail = ref<AdminUserItem | null>(null)

async function load() {
  loading.value = true
  try {
    data.value = await userApi.page({ ...query })
  } finally {
    loading.value = false
  }
}

async function loadSummary() {
  const [pending, active, disabled] = await Promise.all([
    userApi.page({ status: 'PENDING', pageNum: 1, pageSize: 1 }).catch(() => null),
    userApi.page({ status: 'ACTIVE', pageNum: 1, pageSize: 1 }).catch(() => null),
    userApi.page({ status: 'DISABLED', pageNum: 1, pageSize: 1 }).catch(() => null)
  ])
  summary.pending = Number(pending?.total || 0)
  summary.active = Number(active?.total || 0)
  summary.disabled = Number(disabled?.total || 0)
}

async function refresh() { await Promise.all([load(), loadSummary()]) }

function search() { query.pageNum = 1; load() }
function setStatus(status: string) {
  query.status = query.status === status ? '' : status
  query.pageNum = 1
  load()
}
function resetFilters() {
  query.keyword = ''; query.status = ''; query.role = ''; query.pageNum = 1
  load()
}

function openApprove(row: AdminUserItem) {
  approveTarget.value = row
  approveForm.role = row.requestedRole || (row.role === 'ADMIN' ? 'ADMIN' : row.role) || 'INSPECTOR'
  approveForm.orgName = row.orgName || ''
  approveForm.department = row.department || ''
  approveVisible.value = true
}

async function submitApprove() {
  if (!approveTarget.value) return
  if (!approveForm.orgName.trim()) { ElMessage.warning('请核定所属单位/集体'); return }
  actionLoading.value = true
  try {
    await userApi.approve(approveTarget.value.id, {
      role: approveForm.role,
      orgName: approveForm.orgName.trim(),
      department: approveForm.department.trim()
    })
    ElMessage.success(`已通过 ${approveTarget.value.realName} 的实名申请`)
    approveVisible.value = false
    await refresh()
  } finally {
    actionLoading.value = false
  }
}

async function reject(row: AdminUserItem) {
  try {
    const { value } = await ElMessageBox.prompt(
      `驳回 ${row.realName} 的注册申请，原因将展示给本人并写入审计日志。`,
      '驳回申请',
      {
        inputType: 'textarea', inputPlaceholder: '例如：工号与单位通讯录不一致，请补充证明材料',
        inputValidator: (v: string) => (!!v && v.trim().length >= 2) || '请填写至少 2 个字的原因',
        confirmButtonText: '确认驳回', cancelButtonText: '取消', type: 'warning'
      }
    )
    await userApi.reject(row.id, value.trim())
    ElMessage.success('申请已驳回')
    await refresh()
  } catch { /* 用户取消或请求失败已由拦截器提示 */ }
}

async function disable(row: AdminUserItem) {
  try {
    const { value } = await ElMessageBox.prompt(
      `停用 ${row.realName} 后，其全部登录令牌立即失效，无法继续执行任何业务操作。`,
      '停用账号',
      {
        inputType: 'textarea', inputPlaceholder: '填写停用原因，如离岗、调动、违规操作',
        inputValidator: (v: string) => (!!v && v.trim().length >= 2) || '请填写至少 2 个字的原因',
        confirmButtonText: '确认停用', cancelButtonText: '取消', type: 'warning'
      }
    )
    await userApi.disable(row.id, value.trim())
    ElMessage.success('账号已停用，旧会话已撤销')
    await refresh()
  } catch { /* ignore */ }
}

async function enable(row: AdminUserItem) {
  try {
    await ElMessageBox.confirm(`确认恢复 ${row.realName} 的账号？恢复后可按原岗位重新登录。`, '恢复账号', {
      type: 'warning', confirmButtonText: '确认恢复', cancelButtonText: '取消'
    })
    await userApi.enable(row.id)
    ElMessage.success('账号已恢复')
    await refresh()
  } catch { /* ignore */ }
}

function openRole(row: AdminUserItem) {
  roleTarget.value = row
  roleValue.value = row.role
  roleVisible.value = true
}

async function submitRole() {
  if (!roleTarget.value) return
  actionLoading.value = true
  try {
    await userApi.changeRole(roleTarget.value.id, roleValue.value)
    ElMessage.success('岗位已调整，该用户需重新登录后按新权限作业')
    roleVisible.value = false
    await refresh()
  } finally {
    actionLoading.value = false
  }
}

async function resetPassword(row: AdminUserItem) {
  try {
    await ElMessageBox.confirm(
      `重置 ${row.realName} 的密码后，其全部登录会话立即失效，需使用新临时密码重新登录。`,
      '重置密码',
      { type: 'warning', confirmButtonText: '生成临时密码', cancelButtonText: '取消' }
    )
    resetLoading.value = true
    resetTarget.value = row
    resetInfo.value = await userApi.resetPassword(row.id)
    resetVisible.value = true
    await refresh()
  } catch { /* 取消或请求失败已提示 */ } finally {
    resetLoading.value = false
  }
}

async function copyTempPassword() {
  if (!resetInfo.value) return
  try {
    await navigator.clipboard.writeText(resetInfo.value.temporaryPassword)
    ElMessage.success('临时密码已复制')
  } catch {
    ElMessage.warning('浏览器未授权剪贴板，请手动选择复制')
  }
}

async function openDetail(row: AdminUserItem) {
  detail.value = row
  detailVisible.value = true
  try { detail.value = await userApi.detail(row.id) } catch { /* 保留列表数据 */ }
}

function statusText(status?: string) { return STATUS_LABEL[status || ''] || status || '—' }
function roleText(role?: string) { return ROLE_LABEL[role || ''] || role || '—' }
function fmt(value?: string) { return value ? value.replace('T', ' ').slice(0, 16) : '—' }
function ipText(ip?: string) {
  if (!ip) return '—'
  return ip === '127.0.0.1' || ip === '::1' || ip === '0:0:0:0:0:0:0:1' ? '本机内网' : ip
}
function rowClass({ row }: { row: AdminUserItem }) { return row.status === 'PENDING' ? 'is-pending-row' : '' }

onMounted(refresh)
</script>

<template>
  <div class="page">
    <header class="roster-head">
      <div class="roster-head__text">
        <span class="roster-head__kicker mono">ACCESS / ROSTER · 人员准入与权限台账</span>
        <h1>账号与岗位治理</h1>
        <p>实名申请核验、岗位核定、停用与恢复。权限变更即时撤销旧会话。</p>
      </div>
      <div class="roster-head__stats">
        <button class="roster-stat" :class="{ 'is-active': query.status === 'PENDING' }" @click="setStatus('PENDING')">
          <span>待核验</span><b class="mono">{{ String(summary.pending).padStart(2, '0') }}</b>
        </button>
        <button class="roster-stat" :class="{ 'is-active': query.status === 'ACTIVE' }" @click="setStatus('ACTIVE')">
          <span>在用</span><b class="mono">{{ String(summary.active).padStart(2, '0') }}</b>
        </button>
        <button class="roster-stat" :class="{ 'is-active': query.status === 'DISABLED' }" @click="setStatus('DISABLED')">
          <span>停用</span><b class="mono">{{ String(summary.disabled).padStart(2, '0') }}</b>
        </button>
      </div>
      <div class="roster-head__actions">
        <el-button @click="refresh">刷新台账</el-button>
      </div>
    </header>

    <section class="roster-panel">
      <div class="control-band">
        <el-input v-model="query.keyword" clearable placeholder="姓名 / 账号 / 工号 / 单位"
                  class="control-search" @keydown.enter="search" @clear="search" />
        <el-select v-model="query.status" clearable placeholder="全部状态" style="width:128px" @change="search">
          <el-option label="待审批" value="PENDING" />
          <el-option label="正常在用" value="ACTIVE" />
          <el-option label="已驳回" value="REJECTED" />
          <el-option label="已停用" value="DISABLED" />
        </el-select>
        <el-select v-model="query.role" clearable placeholder="全部岗位" style="width:128px" @change="search">
          <el-option label="系统管理员" value="ADMIN" />
          <el-option label="巡检员" value="INSPECTOR" />
          <el-option label="维修员" value="REPAIRER" />
        </el-select>
        <el-button type="primary" plain @click="search">查询</el-button>
        <el-button link @click="resetFilters">重置条件</el-button>
        <span class="control-count mono">{{ total }} RECORDS</span>
      </div>

      <div class="rule-strip">
        <span class="rule-strip__mark mono">RULE</span>
        <span>待审批账号不能登录，也不签发令牌。</span>
        <i></i>
        <span>停用或调岗立即撤销全部旧会话。</span>
        <i></i>
        <span>系统至少保留一名在用管理员。</span>
      </div>

      <el-table :data="rows" v-loading="loading" class="roster-table" row-key="id"
                :row-class-name="rowClass">
        <el-table-column label="账号 / 姓名" min-width="168">
          <template #default="{ row }">
            <div class="person">
              <b>{{ row.realName || '未填写' }}</b>
              <span class="mono">@{{ row.username }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="实名与组织" min-width="210">
          <template #default="{ row }">
            <div class="identity-cell">
              <span>{{ row.orgName || '未核定' }}</span>
              <em>{{ row.department || '未填写部门' }} · 工号 <span class="mono">{{ row.employeeNo || '—' }}</span></em>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="岗位" width="142">
          <template #default="{ row }">
            <div class="identity-cell">
              <span>{{ roleText(row.role) }}</span>
              <em v-if="row.status === 'PENDING'">申请：{{ roleText(row.requestedRole) }}</em>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="116">
          <template #default="{ row }">
            <span class="state" :class="`is-${(row.status || '').toLowerCase()}`">
              <i></i>{{ statusText(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="最近登录" width="148">
          <template #default="{ row }"><span class="mono time">{{ row.lastLoginAt ? fmt(row.lastLoginAt) : '从未登录' }}</span></template>
        </el-table-column>
        <el-table-column label="注册时间" width="148">
          <template #default="{ row }"><span class="mono time">{{ fmt(row.createTime) }}</span></template>
        </el-table-column>
        <el-table-column label="处置" width="250" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button v-if="row.status === 'PENDING'" link type="primary" @click="openApprove(row)">核验</el-button>
              <el-button v-if="row.status === 'PENDING'" link type="danger" @click="reject(row)">驳回</el-button>
              <el-button v-if="row.status === 'REJECTED'" link type="primary" @click="openApprove(row)">重新核验</el-button>
              <el-button v-if="row.status === 'ACTIVE'" link @click="openRole(row)">调岗</el-button>
              <el-button v-if="row.status === 'ACTIVE'" link @click="resetPassword(row)">重置口令</el-button>
              <el-button v-if="row.status === 'ACTIVE'" link type="danger" @click="disable(row)">停用</el-button>
              <el-button v-if="row.status === 'DISABLED'" link type="primary" @click="enable(row)">恢复</el-button>
              <el-button link @click="openDetail(row)">档案</el-button>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <div class="empty-ledger">
            <span class="mono">NO RECORDS</span>
            <b>当前筛选条件下没有人员记录</b>
            <p>可重置筛选条件，或让新成员从实名注册页提交准入申请。</p>
            <el-button size="small" @click="resetFilters">重置筛选</el-button>
          </div>
        </template>
      </el-table>

      <div class="pager">
        <el-pagination background layout="total, sizes, prev, pager, next" :total="total"
                       :page-sizes="[10, 20, 50]" v-model:current-page="query.pageNum"
                       v-model:page-size="query.pageSize" @current-change="load" @size-change="search" />
      </div>
    </section>

    <el-dialog v-model="approveVisible" title="实名准入核验" width="520px" destroy-on-close>
      <div v-if="approveTarget" class="review-card">
        <div class="review-card__head">
          <span class="mono">APPLICATION / {{ approveTarget.username }}</span>
          <span class="state is-pending"><i></i>待核验</span>
        </div>
        <dl class="review-card__list">
          <div><dt>申请人</dt><dd>{{ approveTarget.realName }}</dd></div>
          <div><dt>单位 / 部门</dt><dd>{{ approveTarget.orgName || '未填写' }} / {{ approveTarget.department || '未填写' }}</dd></div>
          <div><dt>工号</dt><dd class="mono">{{ approveTarget.employeeNo || '—' }}</dd></div>
          <div><dt>联系方式</dt><dd class="mono">{{ approveTarget.phone }}<template v-if="approveTarget.email"> · {{ approveTarget.email }}</template></dd></div>
          <div><dt>申请岗位</dt><dd>{{ roleText(approveTarget.requestedRole) }}</dd></div>
        </dl>
      </div>
      <el-form label-position="top" class="review-form">
        <el-form-item label="核定岗位" required>
          <el-select v-model="approveForm.role" style="width:100%">
            <el-option label="巡检员 · 巡检执行与缺陷上报" value="INSPECTOR" />
            <el-option label="维修员 · 工单接单与检修处置" value="REPAIRER" />
            <el-option label="系统管理员 · 账号与设备治理" value="ADMIN" />
          </el-select>
        </el-form-item>
        <el-form-item label="核定所属单位 / 集体" required>
          <el-input v-model="approveForm.orgName" placeholder="以单位通讯录为准" />
        </el-form-item>
        <el-form-item label="核定部门 / 班组">
          <el-input v-model="approveForm.department" placeholder="如：配电运维中心" />
        </el-form-item>
      </el-form>
      <div class="dialog-note">审批通过后账号立即可登录，并按核定岗位获得最小业务权限。该操作写入审计日志。</div>
      <template #footer>
        <el-button @click="approveVisible = false">取消</el-button>
        <el-button type="primary" :loading="actionLoading" @click="submitApprove">通过核验</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="roleVisible" title="调整岗位" width="430px" destroy-on-close>
      <p class="dialog-lede">调整后该用户全部旧令牌立即失效，需重新登录后按新岗位权限作业。</p>
      <el-select v-model="roleValue" style="width:100%">
        <el-option label="巡检员" value="INSPECTOR" />
        <el-option label="维修员" value="REPAIRER" />
        <el-option label="系统管理员" value="ADMIN" />
      </el-select>
      <template #footer>
        <el-button @click="roleVisible = false">取消</el-button>
        <el-button type="primary" :loading="actionLoading" @click="submitRole">确认调整</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="resetVisible" title="一次性临时口令" width="490px" destroy-on-close>
      <p v-if="resetTarget" class="dialog-lede">
        {{ resetTarget.realName }}（@{{ resetTarget.username }}）的旧会话已全部撤销。临时口令仅显示这一次，本人首次登录后必须修改。
      </p>
      <div class="temp-secret">
        <code>{{ resetInfo?.temporaryPassword }}</code>
        <el-button size="small" @click="copyTempPassword">复制</el-button>
      </div>
      <div class="dialog-note is-warn">不要通过群聊或截图长期留存临时口令；交付完成后请提醒本人立即改密。</div>
      <template #footer>
        <el-button type="primary" @click="resetVisible = false">我已交付</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailVisible" title="人员档案" size="440px">
      <template v-if="detail">
        <div class="archive-head">
          <span class="mono archive-head__no">{{ detail.employeeNo || 'UNASSIGNED' }}</span>
          <div><b>{{ detail.realName }}</b><span>@{{ detail.username }} · {{ roleText(detail.role) }}</span></div>
          <span class="state" :class="`is-${(detail.status || '').toLowerCase()}`"><i></i>{{ statusText(detail.status) }}</span>
        </div>
        <div v-if="detail.statusReason" class="reason-box">
          <span>{{ detail.status === 'DISABLED' ? '停用原因' : '驳回原因' }}</span>
          <p>{{ detail.statusReason }}</p>
        </div>
        <dl class="archive-list">
          <div><dt>所属单位</dt><dd>{{ detail.orgName || '—' }}</dd></div>
          <div><dt>部门 / 班组</dt><dd>{{ detail.department || '—' }}</dd></div>
          <div><dt>工号</dt><dd class="mono">{{ detail.employeeNo || '—' }}</dd></div>
          <div><dt>申请岗位</dt><dd>{{ roleText(detail.requestedRole) }}</dd></div>
          <div><dt>手机号</dt><dd class="mono">{{ detail.phone || '—' }}</dd></div>
          <div><dt>工作邮箱</dt><dd>{{ detail.email || '—' }}</dd></div>
          <div><dt>两步验证</dt><dd>{{ detail.mfaEnabled ? '已启用' : '未启用' }}</dd></div>
          <div><dt>注册时间</dt><dd class="mono">{{ fmt(detail.createTime) }}</dd></div>
          <div><dt>审批时间</dt><dd class="mono">{{ fmt(detail.approvedAt) }}</dd></div>
          <div><dt>最近登录</dt><dd class="mono">{{ fmt(detail.lastLoginAt) }}</dd></div>
          <div><dt>登录来源</dt><dd class="mono">{{ ipText(detail.lastLoginIp) }}</dd></div>
        </dl>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.roster-head {
  display: flex; align-items: center; gap: 30px;
  padding: 20px 22px; background: var(--bg-surface); border: 1px solid var(--border);
  border-left: 3px solid var(--ink-950);
}
.roster-head__text { min-width: 0; }
.roster-head__kicker { font-size: 8px; letter-spacing: .14em; color: var(--text-subtle); }
.roster-head__text h1 { margin: 7px 0 0; font-size: 19px; font-weight: 600; color: var(--text-strong); }
.roster-head__text p { margin: 5px 0 0; font-size: 10.5px; color: var(--text-subtle); line-height: 1.6; }
.roster-head__stats { margin-left: auto; display: flex; align-items: stretch; }
.roster-stat {
  min-width: 76px; padding: 2px 16px; background: transparent; border: 0; border-left: 1px solid var(--border);
  text-align: left; cursor: pointer; font-family: inherit;
}
.roster-stat span { display: block; font-size: 9px; color: var(--text-subtle); }
.roster-stat b { display: block; margin-top: 3px; font-size: 21px; font-weight: 500; color: var(--text-strong); }
.roster-stat.is-active b { color: #b0621c; }
.roster-stat:hover b { color: #b0621c; }
.roster-head__actions { display: flex; gap: 8px; }

.roster-panel { background: var(--bg-surface); border: 1px solid var(--border); padding: 18px 20px 16px; }
.control-band { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding-bottom: 14px; border-bottom: 1px solid var(--border); }
.control-search { width: 300px; }
.control-band :deep(.el-input__wrapper), .roster-panel :deep(.el-select__wrapper) { border-radius: 2px; }
.control-count { margin-left: auto; font-size: 8.5px; letter-spacing: .12em; color: var(--text-subtle); }

.rule-strip { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding: 9px 0 13px; font-size: 9.5px; color: var(--text-subtle); }
.rule-strip__mark { font-size: 8px; letter-spacing: .14em; color: #b0621c; }
.rule-strip i { width: 1px; height: 10px; background: var(--border); }

.roster-table { border-top: 1px solid var(--border); }
.roster-table :deep(th.el-table__cell) { background: var(--bg-subtle); color: var(--text-subtle); font-size: 9.5px; font-weight: 500; letter-spacing: .06em; }
.roster-table :deep(td.el-table__cell) { border-bottom-color: var(--border-soft); }
.roster-table :deep(.is-pending-row td:first-child) { box-shadow: inset 2px 0 0 #b0621c; }
.roster-table :deep(.is-pending-row) { background: #fdfaf5; }
.person b { display: block; font-size: 12px; font-weight: 500; color: var(--text-strong); }
.person span { display: block; margin-top: 2px; font-size: 9px; color: var(--text-subtle); }
.identity-cell span { display: block; font-size: 11px; color: var(--text); line-height: 1.5; }
.identity-cell em { display: block; margin-top: 2px; font-style: normal; font-size: 9px; color: var(--text-subtle); line-height: 1.5; }
.time { font-size: 9.5px; color: var(--text-subtle); }
.state { display: inline-flex; align-items: center; gap: 6px; font-size: 10px; color: var(--text-muted); white-space: nowrap; }
.state i { width: 5px; height: 5px; border-radius: 50%; background: var(--text-subtle); }
.state.is-active i { background: #2e7d4f; }
.state.is-pending i { background: #a86a12; }
.state.is-disabled i, .state.is-rejected i { background: #b03a2c; }
.row-actions { display: flex; gap: 2px; flex-wrap: wrap; }
.row-actions :deep(.el-button) { font-size: 10px; }

.pager { display: flex; justify-content: flex-end; margin-top: 14px; }
.empty-ledger { padding: 42px 20px; display: flex; flex-direction: column; align-items: center; gap: 5px; }
.empty-ledger span { font-size: 8px; letter-spacing: .14em; color: var(--text-subtle); }
.empty-ledger b { font-size: 12px; font-weight: 500; color: var(--text-strong); }
.empty-ledger p { margin: 0 0 8px; font-size: 10.5px; color: var(--text-subtle); }

.review-card { border: 1px solid var(--border); background: var(--bg-subtle); margin-bottom: 18px; }
.review-card__head { display: flex; justify-content: space-between; padding: 8px 12px; border-bottom: 1px solid var(--border); font-size: 8px; letter-spacing: .1em; color: var(--text-subtle); }
.review-card__list { margin: 0; padding: 6px 12px; }
.review-card__list > div { display: flex; justify-content: space-between; gap: 16px; padding: 6px 0; border-bottom: 1px dashed var(--border-soft); font-size: 10.5px; }
.review-card__list > div:last-child { border-bottom: none; }
.review-card__list dt { color: var(--text-subtle); }
.review-card__list dd { margin: 0; color: var(--text-strong); text-align: right; }
.review-form :deep(.el-form-item__label) { font-size: 10.5px; color: var(--text-muted); padding-bottom: 4px; }
.dialog-note { font-size: 10px; line-height: 1.7; color: var(--text-subtle); background: var(--bg-subtle); border-left: 2px solid var(--border-strong); padding: 9px 11px; }
.dialog-note.is-warn { border-left-color: #b0621c; color: var(--text-muted); }
.dialog-lede { margin: 0 0 14px; font-size: 11px; line-height: 1.75; color: var(--text-subtle); }
.temp-secret { display: flex; align-items: center; gap: 10px; margin: 0 0 14px; padding: 14px; background: var(--ink-950); }
.temp-secret code { flex: 1; font-family: var(--font-mono); font-size: 16px; letter-spacing: .05em; color: #e8e6e1; word-break: break-all; }

.archive-head { display: flex; align-items: flex-start; gap: 12px; padding-bottom: 16px; border-bottom: 1px solid var(--border); margin-bottom: 14px; }
.archive-head__no { flex: 0 0 auto; padding: 3px 6px; border: 1px solid var(--border); font-size: 8px; color: #b0621c; }
.archive-head b { display: block; font-size: 16px; color: var(--text-strong); }
.archive-head span:not(.archive-head__no):not(.state) { display: block; margin-top: 3px; font-size: 9.5px; color: var(--text-subtle); }
.archive-head .state { margin-left: auto; }
.reason-box { background: #fbf4f2; border-left: 2px solid #b03a2c; padding: 9px 11px; margin-bottom: 14px; }
.reason-box span { font-size: 9px; color: var(--text-subtle); }
.reason-box p { margin: 4px 0 0; font-size: 11px; color: var(--text); line-height: 1.6; }
.archive-list { margin: 0; padding: 0; }
.archive-list > div { display: flex; justify-content: space-between; gap: 18px; padding: 9px 0; border-bottom: 1px solid var(--border-soft); font-size: 11px; }
.archive-list dt { color: var(--text-subtle); }
.archive-list dd { margin: 0; text-align: right; color: var(--text-strong); }

@media (max-width: 1100px) {
  .roster-head { flex-wrap: wrap; }
  .roster-head__stats { margin-left: 0; width: 100%; border-top: 1px solid var(--border); padding-top: 10px; }
  .roster-stat:first-child { border-left: none; padding-left: 0; }
  .roster-head__actions { margin-left: auto; }
}
@media (max-width: 700px) {
  .roster-head { padding: 16px; }
  .roster-head__stats { justify-content: space-between; }
  .control-search { width: 100%; }
  .control-count { width: 100%; margin-left: 0; }
  .roster-panel { padding: 14px 12px; }
}
</style>