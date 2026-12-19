<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi, qualificationApi, userApi, type QualificationItem, type UserProfile } from '../api'
import { getAuth } from '../utils/auth'

const router = useRouter()
const loading = ref(true)
const loadError = ref(false)
const saving = ref(false)
const profile = ref<UserProfile | null>(null)
const qualifications = ref<QualificationItem[]>([])
const mfa = ref<Record<string, any>>({})
const editing = ref(false)
const contact = reactive({ phone: '', email: '' })

const ROLE_LABEL: Record<string, string> = { ADMIN: '系统管理员', INSPECTOR: '巡检员', REPAIRER: '维修员' }
const STATUS_LABEL: Record<string, string> = { ACTIVE: '正常在用', PENDING: '待审批', REJECTED: '已驳回', DISABLED: '已停用' }
const ROLE_DUTY: Record<string, string> = {
  ADMIN: '账号审批、组织核定、设备台账与审计治理',
  INSPECTOR: '巡检执行、缺陷上报、工单处置',
  REPAIRER: '工单接单、检修处置、结果回填'
}
const QUAL_LABEL: Record<string, string> = {
  HIGH_VOLTAGE: '高压电工作业证',
  TICKET_ISSUER: '工作票签发人',
  TICKET_PERMITTER: '工作票许可人',
  OPERATOR: '倒闸操作人',
  GUARDIAN: '作业监护人',
  WORK_LEADER: '工作负责人'
}
const auth = getAuth()
const roleLabel = computed(() => ROLE_LABEL[profile.value?.role || ''] || profile.value?.role || '')
const statusLabel = computed(() => STATUS_LABEL[profile.value?.status || ''] || profile.value?.status || '')
const activeQualifications = computed(() => qualifications.value.filter(q =>
  q.status === 'ACTIVE' && !!q.validUntil && new Date(q.validUntil).getTime() >= Date.now()
))
const expiredCount = computed(() => qualifications.value.filter(q => {
  if (!q.validUntil) return false
  return new Date(q.validUntil).getTime() < Date.now()
}).length)

async function load() {
  loading.value = true
  loadError.value = false
  try {
    profile.value = await userApi.profile()
    contact.phone = profile.value.phone || ''
    contact.email = profile.value.email || ''
    const [quals, mfaStatus] = await Promise.all([
      qualificationApi.my().catch(() => [] as QualificationItem[]),
      authApi.mfaStatus().catch(() => ({}))
    ])
    qualifications.value = quals
    mfa.value = mfaStatus
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

function beginEdit() {
  contact.phone = profile.value?.phone || ''
  contact.email = profile.value?.email || ''
  editing.value = true
}

async function saveContact() {
  if (!/^1[3-9]\d{9}$/.test(contact.phone)) { ElMessage.warning('请输入有效的 11 位手机号'); return }
  if (contact.email && !/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(contact.email)) {
    ElMessage.warning('工作邮箱格式不正确'); return
  }
  saving.value = true
  try {
    await userApi.updateProfile(contact.phone, contact.email || undefined)
    ElMessage.success('联系方式已更新')
    editing.value = false
    await load()
  } finally {
    saving.value = false
  }
}

function fmt(value?: string) { return value ? value.replace('T', ' ').slice(0, 16) : '—' }
function ipText(ip?: string) {
  if (!ip) return '—'
  return ip === '127.0.0.1' || ip === '::1' || ip === '0:0:0:0:0:0:0:1' ? '本机内网' : ip
}
function qualText(code: string) { return QUAL_LABEL[code] || code }
function goSecurity() { router.push('/account') }
onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <header v-if="profile" class="file-head">
      <div class="file-head__code">
        <span class="mono">PERSONNEL FILE</span>
        <b class="mono">{{ profile.employeeNo || 'UNASSIGNED' }}</b>
      </div>
      <div class="file-head__title">
        <h1>{{ profile.realName }}</h1>
        <p><span class="mono">@{{ profile.username }}</span> · {{ roleLabel }}</p>
      </div>
      <div class="file-head__state">
        <span class="state-dot" :class="`is-${(profile.status || '').toLowerCase()}`">{{ statusLabel }}</span>
        <em class="mono">{{ profile.orgName || '组织未核定' }}</em>
      </div>
      <div class="file-head__actions">
        <el-button @click="load">刷新档案</el-button>
        <el-button type="primary" plain @click="goSecurity">账号安全</el-button>
      </div>
    </header>

    <div v-if="profile" class="file-body">
      <aside class="dossier-nav">
        <div class="dossier-nav__label mono">DOSSIER INDEX</div>
        <nav>
          <a href="#identity">01 <span>身份与组织</span></a>
          <a href="#contact">02 <span>联系方式</span></a>
          <a href="#qualification">03 <span>作业资质</span></a>
          <a href="#security">04 <span>账号安全</span></a>
        </nav>

        <div class="dossier-nav__stamp">
          <span class="mono">账号来源</span>
          <b>{{ profile.approvedAt ? '审批开通' : '初始账号' }}</b>
          <em class="mono">{{ profile.approvedAt ? fmt(profile.approvedAt) : '首次登录后请改密' }}</em>
        </div>

        <dl class="dossier-nav__meta">
          <div><dt>建档时间</dt><dd class="mono">{{ fmt(profile.createTime) }}</dd></div>
          <div><dt>最近登录</dt><dd class="mono">{{ fmt(profile.lastLoginAt) }}</dd></div>
          <div><dt>来源地址</dt><dd class="mono">{{ ipText(profile.lastLoginIp) }}</dd></div>
        </dl>
      </aside>

      <main class="dossier">
        <section id="identity" class="record-section">
          <div class="record-head">
            <span class="record-head__no mono">01</span>
            <h2>身份与组织</h2>
            <em class="mono">IDENTITY &amp; ORGANIZATION</em>
          </div>
          <div class="record-grid">
            <div class="record"><span>真实姓名</span><b>{{ profile.realName }}</b></div>
            <div class="record"><span>系统岗位</span><b>{{ roleLabel }}</b></div>
            <div class="record"><span>工号 / 员工编号</span><b class="mono">{{ profile.employeeNo || '—' }}</b></div>
            <div class="record"><span>所属电网单位 / 集体</span><b>{{ profile.orgName || '未核定' }}</b></div>
            <div class="record"><span>部门 / 班组</span><b>{{ profile.department || '未核定' }}</b></div>
            <div class="record"><span>岗位职责</span><b>{{ ROLE_DUTY[profile.role] || '按岗位授权执行运维业务' }}</b></div>
          </div>
          <p class="record-note">
            实名信息、工号、单位与岗位由管理员核定，不能在本页自助修改。如发生调岗或单位变更，请联系管理员调整。
          </p>
        </section>

        <section id="contact" class="record-section">
          <div class="record-head">
            <span class="record-head__no mono">02</span>
            <h2>联系方式</h2>
            <em class="mono">CONTACT</em>
            <el-button v-if="!editing" link class="record-head__action" @click="beginEdit">编辑</el-button>
          </div>

          <div v-if="!editing" class="contact-table">
            <div><span>手机号</span><b class="mono">{{ profile.phone || '未填写' }}</b></div>
            <div><span>工作邮箱</span><b>{{ profile.email || '未填写' }}</b></div>
            <div><span>最近登录</span><b class="mono">{{ fmt(profile.lastLoginAt) }}</b></div>
            <div><span>登录来源</span><b class="mono">{{ ipText(profile.lastLoginIp) }}</b></div>
          </div>
          <div v-else class="contact-edit">
            <label class="mini-field"><span>手机号</span><el-input v-model="contact.phone" maxlength="11" placeholder="11 位手机号" /></label>
            <label class="mini-field"><span>工作邮箱</span><el-input v-model="contact.email" placeholder="选填" /></label>
            <div class="contact-edit__actions">
              <el-button @click="editing = false">取消</el-button>
              <el-button type="primary" :loading="saving" @click="saveContact">保存</el-button>
            </div>
          </div>
        </section>

        <section id="qualification" class="record-section">
          <div class="record-head">
            <span class="record-head__no mono">03</span>
            <h2>作业资质</h2>
            <em class="mono">WORK QUALIFICATION</em>
            <span class="record-head__count mono">{{ activeQualifications.length }} VALID<template v-if="expiredCount"> / {{ expiredCount }} EXPIRED</template></span>
          </div>

          <div v-if="!qualifications.length" class="ledger-empty">
            暂无登记资质。高压作业、工作票签发、许可等岗位须由管理员登记并核验证书。
          </div>
          <div v-else class="ledger">
            <div class="ledger__head mono">
              <span>资质类别</span><span>证书编号</span><span>发证机构</span><span>有效期至</span><span>状态</span>
            </div>
            <div v-for="q in qualifications" :key="q.id" class="ledger__row">
              <span class="ledger__type">{{ qualText(q.qualificationType) }}<em v-if="q.verificationStatus === 'DEMO'" class="ledger__demo">演示</em></span>
              <span class="mono">{{ q.certificateNo }}</span>
              <span>{{ q.issuingAuthority || '—' }}</span>
              <span class="mono" :class="{ 'is-expired': q.validUntil && new Date(q.validUntil).getTime() < Date.now() }">{{ q.validUntil || '—' }}</span>
              <span class="ledger__state" :class="{ 'is-off': q.status !== 'ACTIVE' }">{{ q.status === 'ACTIVE' ? '有效' : '已撤销' }}</span>
            </div>
          </div>
        </section>

        <section id="security" class="record-section">
          <div class="record-head">
            <span class="record-head__no mono">04</span>
            <h2>账号安全</h2>
            <em class="mono">ACCOUNT SECURITY</em>
            <el-button link class="record-head__action" @click="goSecurity">进入安全设置</el-button>
          </div>

          <div class="security-list">
            <div class="security-row">
              <div><span>两步验证</span><em>TOTP 动态验证码</em></div>
              <b :class="{ 'is-warn': !mfa.enabled }">{{ mfa.enabled ? '已启用' : '未启用' }}</b>
            </div>
            <div class="security-row">
              <div><span>最近改密</span><em>改密后全部旧会话立即失效</em></div>
              <b class="mono">{{ profile.passwordChangedAt ? fmt(profile.passwordChangedAt) : '未修改' }}</b>
            </div>
            <div class="security-row">
              <div><span>登录令牌</span><em>数据库持久令牌，8 小时后过期</em></div>
              <b>8 小时</b>
            </div>
            <div class="security-row">
              <div><span>审计记录</span><em>登录、审批、停用与业务操作全量留痕</em></div>
              <b>已开启</b>
            </div>
          </div>
        </section>
      </main>
    </div>

    <section v-else-if="loadError" class="load-error">
      <span class="mono">PROFILE / UNAVAILABLE</span>
      <h2>人员档案暂时无法加载</h2>
      <p>可能是服务暂时不可用或会话已失效。请先重试；若仍失败，返回看板后重新登录。</p>
      <div>
        <el-button type="primary" @click="load">重新加载</el-button>
        <el-button @click="router.push('/dashboard')">返回看板</el-button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.load-error { max-width: 620px; margin: 60px auto; padding: 28px 32px; background: var(--bg-surface); border: 1px solid var(--border); border-left: 3px solid #b0621c; }
.load-error span { font-size: 8px; letter-spacing: .14em; color: #b0621c; }
.load-error h2 { margin: 10px 0 6px; font-size: 18px; color: var(--text-strong); }
.load-error p { margin: 0 0 18px; font-size: 11.5px; line-height: 1.8; color: var(--text-subtle); }
.file-head {
  display: flex; align-items: center; gap: 28px;
  padding: 18px 22px;
  background: var(--ink-950); color: #e8e6e1;
  border-radius: 2px;
}
.file-head__code { flex: 0 0 auto; padding-right: 24px; border-right: 1px solid rgba(255,255,255,.12); display: flex; flex-direction: column; gap: 4px; }
.file-head__code span { font-size: 8px; letter-spacing: .18em; color: var(--ink-400); }
.file-head__code b { font-size: 12px; font-weight: 500; color: #d08a45; letter-spacing: .06em; }
.file-head__title { min-width: 0; }
.file-head__title h1 { margin: 0; font-size: 24px; font-weight: 600; letter-spacing: .02em; color: #f4f3f0; }
.file-head__title p { margin: 4px 0 0; font-size: 10.5px; color: var(--ink-400); }
.file-head__state { margin-left: auto; display: flex; flex-direction: column; align-items: flex-end; gap: 4px; }
.file-head__state em { font-style: normal; font-size: 9px; color: var(--ink-400); }
.state-dot { display: inline-flex; align-items: center; gap: 6px; font-size: 11px; color: #d8d6d0; }
.state-dot::before { content: ''; width: 6px; height: 6px; border-radius: 50%; background: var(--ink-400); }
.state-dot.is-active::before { background: #5e9c74; }
.state-dot.is-pending::before { background: #c98a3e; }
.state-dot.is-disabled::before, .state-dot.is-rejected::before { background: #b06a5f; }
.file-head__actions { display: flex; gap: 8px; }
.file-head__actions :deep(.el-button) { border-radius: 2px; background: transparent; border-color: rgba(255,255,255,.22); color: #e2e0db; }
.file-head__actions :deep(.el-button--primary) { color: #d08a45; border-color: rgba(208,138,69,.55); }

.file-body { display: grid; grid-template-columns: 238px minmax(0, 1fr); gap: 18px; align-items: start; }
.dossier-nav {
  background: var(--bg-surface); border: 1px solid var(--border);
  padding: 20px 18px; position: sticky; top: 16px;
}
.dossier-nav__label { font-size: 8px; letter-spacing: .16em; color: var(--text-subtle); padding-bottom: 12px; border-bottom: 1px solid var(--border); }
.dossier-nav nav { display: flex; flex-direction: column; margin-top: 8px; }
.dossier-nav nav a {
  display: flex; gap: 10px; padding: 9px 0; border-bottom: 1px solid var(--border-soft);
  color: var(--text-muted); font-size: 11px; text-decoration: none;
}
.dossier-nav nav a span { color: var(--text); }
.dossier-nav nav a:hover { color: var(--accent-strong); }
.dossier-nav__stamp { margin-top: 20px; padding: 12px; border: 1px solid #b0621c; display: flex; flex-direction: column; gap: 5px; transform: rotate(-1.5deg); }
.dossier-nav__stamp span { font-size: 8px; letter-spacing: .16em; color: #b0621c; }
.dossier-nav__stamp b { font-size: 13px; font-weight: 600; color: #96520f; }
.dossier-nav__stamp em { font-style: normal; font-size: 9px; color: var(--text-subtle); }
.dossier-nav__meta { margin: 22px 0 0; padding: 14px 0 0; border-top: 1px solid var(--border-soft); }
.dossier-nav__meta > div { display: flex; justify-content: space-between; gap: 12px; padding: 5px 0; font-size: 9.5px; }
.dossier-nav__meta dt { color: var(--text-subtle); }
.dossier-nav__meta dd { margin: 0; color: var(--text-muted); text-align: right; }

.dossier { background: var(--bg-surface); border: 1px solid var(--border); padding: 0 28px 10px; }
.record-section { padding: 24px 0; border-bottom: 1px solid var(--border); scroll-margin-top: 12px; }
.record-section:last-child { border-bottom: none; }
.record-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 18px; }
.record-head__no { font-size: 9px; color: #b0621c; letter-spacing: .08em; }
.record-head h2 { margin: 0; font-size: 14px; font-weight: 600; color: var(--text-strong); }
.record-head em { font-style: normal; font-size: 8px; letter-spacing: .14em; color: var(--text-subtle); }
.record-head__action { margin-left: auto; font-size: 11px; }
.record-head__count { margin-left: auto; font-size: 8px; letter-spacing: .1em; color: var(--text-subtle); }

.record-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 0 28px; }
.record { padding: 10px 0 12px; border-bottom: 1px solid var(--border-soft); }
.record span { display: block; font-size: 9.5px; color: var(--text-subtle); margin-bottom: 5px; }
.record b { font-size: 12.5px; font-weight: 500; color: var(--text-strong); line-height: 1.6; }
.record-note { margin: 14px 0 0; font-size: 10px; line-height: 1.8; color: var(--text-subtle); }

.contact-table { display: grid; grid-template-columns: 1fr 1fr; gap: 0 28px; }
.contact-table > div { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 11px 0; border-bottom: 1px solid var(--border-soft); }
.contact-table span { font-size: 10px; color: var(--text-subtle); }
.contact-table b { font-size: 12px; font-weight: 500; color: var(--text-strong); }
.contact-edit { display: flex; align-items: flex-end; gap: 14px; flex-wrap: wrap; }
.mini-field { display: flex; flex-direction: column; gap: 5px; width: 220px; }
.mini-field span { font-size: 9.5px; color: var(--text-subtle); }
.contact-edit__actions { display: flex; gap: 8px; margin-left: auto; }

.ledger-empty { font-size: 11px; line-height: 1.8; color: var(--text-subtle); padding: 4px 0 8px; }
.ledger { border-top: 1px solid var(--border); }
.ledger__head, .ledger__row { display: grid; grid-template-columns: 1.3fr 1.4fr 1.3fr 1fr 76px; gap: 14px; align-items: center; padding: 10px 0; border-bottom: 1px solid var(--border-soft); }
.ledger__head { font-size: 8px; letter-spacing: .1em; color: var(--text-subtle); border-bottom-color: var(--border); }
.ledger__row { font-size: 10.5px; color: var(--text-muted); }
.ledger__type { color: var(--text-strong); }
.ledger__demo { margin-left: 5px; padding: 0 4px; border: 1px solid var(--border-strong); color: var(--text-subtle); font-style: normal; font-size: 8px; }
.ledger__row .is-expired { color: var(--danger); }
.ledger__state { font-size: 9px; color: var(--success); }
.ledger__state.is-off { color: var(--text-subtle); }

.security-list { border-top: 1px solid var(--border); }
.security-row { display: flex; align-items: center; justify-content: space-between; gap: 20px; padding: 11px 0; border-bottom: 1px solid var(--border-soft); }
.security-row div { display: flex; align-items: baseline; gap: 12px; }
.security-row span { font-size: 11.5px; color: var(--text-strong); }
.security-row em { font-style: normal; font-size: 9.5px; color: var(--text-subtle); }
.security-row b { font-size: 11px; font-weight: 500; color: var(--text-muted); }
.security-row b.is-warn { color: var(--warning); }

@media (max-width: 1000px) {
  .file-head { flex-wrap: wrap; gap: 16px; }
  .file-head__state { margin-left: 0; align-items: flex-start; }
  .file-head__actions { margin-left: auto; }
  .file-body { grid-template-columns: 1fr; }
  .dossier-nav { position: static; }
  .dossier-nav nav { flex-direction: row; flex-wrap: wrap; gap: 0 18px; }
  .dossier-nav nav a { border-bottom: none; }
  .dossier-nav__stamp, .dossier-nav__meta { display: none; }
  .record-grid { grid-template-columns: 1fr 1fr; }
}
@media (max-width: 680px) {
  .file-head { padding: 16px; }
  .file-head__code { display: none; }
  .file-head__title h1 { font-size: 20px; }
  .file-head__actions { width: 100%; margin-left: 0; }
  .dossier { padding: 0 16px; }
  .record-grid, .contact-table, .ledger__head, .ledger__row { grid-template-columns: 1fr; }
  .ledger__head { display: none; }
  .ledger__row { gap: 4px; padding: 12px 0; }
  .security-row div { flex-direction: column; gap: 3px; }
}
</style>