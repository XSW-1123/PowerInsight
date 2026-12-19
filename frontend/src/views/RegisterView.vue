<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi, type RegisterPayload } from '../api'

const router = useRouter()
const DRAFT_KEY = 'pi-register-draft'
const loading = ref(false)
const submitted = ref<{ username: string; message: string } | null>(null)
const captcha = ref<{ captchaId: string; question: string } | null>(null)
const captchaError = ref(false)
const draftRestored = ref(false)
const confirmed = ref(false)
const form = reactive<RegisterPayload>({
  username: '', password: '', confirmPassword: '', realName: '', phone: '', email: '',
  orgName: '', department: '', employeeNo: '', requestedRole: 'INSPECTOR',
  captchaId: '', captchaAnswer: ''
})

const strength = computed(() => {
  const p = form.password
  let n = 0
  if (p.length >= 12) n++
  if (p.length >= 16) n++
  if (/[A-Z]/.test(p) && /[a-z]/.test(p)) n++
  if (/\d/.test(p)) n++
  if (/[^A-Za-z0-9]/.test(p)) n++
  return Math.min(n, 4)
})
const strengthText = computed(() => ['未达到要求', '偏弱', '可用', '较强', '很强'][strength.value])

async function loadCaptcha() {
  try {
    captcha.value = await authApi.captcha()
    form.captchaId = captcha.value.captchaId
    form.captchaAnswer = ''
    captchaError.value = false
  } catch {
    captcha.value = null
    captchaError.value = true
    form.captchaId = ''
  }
}

function validate(): string | null {
  if (!/^[A-Za-z][A-Za-z0-9._-]{3,31}$/.test(form.username)) return '登录账号需以字母开头，4-32 位'
  if (form.realName.trim().length < 2) return '请填写真实姓名'
  if (!/^1[3-9]\d{9}$/.test(form.phone)) return '请填写有效的 11 位手机号'
  if (form.email && !/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(form.email)) return '工作邮箱格式不正确'
  if (form.orgName.trim().length < 2) return '请填写所属电网单位/集体'
  if (form.employeeNo.trim().length < 2) return '请填写工号/员工编号'
  if (form.password.length < 12) return '密码至少 12 个字符'
  if (form.password !== form.confirmPassword) return '两次输入的密码不一致'
  if (!confirmed.value) return '请确认所填实名信息真实有效'
  if (!form.captchaAnswer.trim()) return '请完成人机验证'
  return null
}

async function submit() {
  const error = validate()
  if (error) { ElMessage.warning(error); return }
  if (!captcha.value) { await loadCaptcha(); ElMessage.warning('验证码已刷新，请重新填写'); return }
  loading.value = true
  try {
    const result = await authApi.register({ ...form, captchaId: captcha.value.captchaId })
    sessionStorage.removeItem(DRAFT_KEY)
    draftRestored.value = false
    submitted.value = { username: result.username, message: result.message }
  } catch {
    await loadCaptcha()
  } finally {
    loading.value = false
  }
}

function backLogin() { router.push('/login') }

function draftPayload() {
  return {
    username: form.username, realName: form.realName, phone: form.phone, email: form.email,
    orgName: form.orgName, department: form.department, employeeNo: form.employeeNo,
    requestedRole: form.requestedRole
  }
}

function clearDraft() {
  sessionStorage.removeItem(DRAFT_KEY)
  draftRestored.value = false
  Object.assign(form, {
    username: '', realName: '', phone: '', email: '', orgName: '', department: '',
    employeeNo: '', requestedRole: 'INSPECTOR'
  })
}

watch(() => draftPayload(), (draft) => {
  const hasContent = Object.values(draft).some(v => String(v).trim().length > 0)
  if (hasContent) sessionStorage.setItem(DRAFT_KEY, JSON.stringify(draft))
  else sessionStorage.removeItem(DRAFT_KEY)
})

onMounted(() => {
  try {
    const raw = sessionStorage.getItem(DRAFT_KEY)
    if (raw) {
      const draft = JSON.parse(raw)
      Object.assign(form, draft)
      draftRestored.value = Object.values(draft).some(v => String(v).trim().length > 0)
    }
  } catch { /* 草稿损坏则忽略 */ }
  loadCaptcha()
})
</script>

<template>
  <div class="intake">
    <header class="intake__bar">
      <button class="intake__brand" @click="backLogin">
        <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <rect x="1.5" y="1.5" width="21" height="21" rx="2" stroke="currentColor" stroke-width="1.2"/>
          <line x1="5" y1="12" x2="19" y2="12" stroke="#b0621c" stroke-width="2.2"/>
          <line x1="9.5" y1="7" x2="9.5" y2="12" stroke="currentColor" stroke-width="1"/>
          <line x1="15" y1="12" x2="15" y2="17" stroke="currentColor" stroke-width="1"/>
        </svg>
        <span>智巡电务</span>
      </button>
      <div class="intake__meta mono">
        <span>FORM 03 / PERSONNEL ACCESS</span>
        <span>SECURE INTAKE</span>
      </div>
      <el-button link class="intake__back" @click="backLogin">返回登录 →</el-button>
    </header>

    <main v-if="!submitted" class="sheet">
      <aside class="sheet__rail">
        <div class="rail__code mono">FORM 03</div>
        <h1 class="rail__title">人员准入<br/>申请单</h1>
        <p class="rail__desc">电网生产账号不开放自助开通。申请经单位与工号核验、岗位核定后方可使用。</p>

        <ol class="route">
          <li class="route__item is-current">
            <span class="route__no mono">01</span>
            <div><b>提交实名申请</b><p>身份、单位、工号与岗位意向</p></div>
          </li>
          <li class="route__item">
            <span class="route__no mono">02</span>
            <div><b>管理员核验</b><p>对照通讯录确认在岗身份</p></div>
          </li>
          <li class="route__item">
            <span class="route__no mono">03</span>
            <div><b>核定最小权限</b><p>开通巡检或维修岗位权限</p></div>
          </li>
        </ol>

        <div class="rail__note">
          <span class="mono">资料最小化</span>
          <p>仅采集运维授权所需信息，不采集身份证号、住址等敏感个人信息。审批动作进入安全审计。</p>
        </div>

        <div class="rail__sign mono">南京工程学院 · 配电运维中心</div>
      </aside>

      <section class="sheet__body">
        <div class="form-head">
          <div>
            <div class="form-head__kicker mono">APPLICATION / 实名准入</div>
            <h2>人员基本信息</h2>
          </div>
          <span class="form-head__state mono">DRAFT · 待提交</span>
        </div>

        <div v-if="draftRestored" class="draft-note">
          <span class="mono">DRAFT</span>
          <p>已恢复上次未提交的申请信息，口令不会保存。</p>
          <el-button link @click="clearDraft">清空草稿</el-button>
        </div>

        <form @submit.prevent="submit">
          <section class="form-section">
            <div class="section-head">
              <span class="section-no mono">01</span>
              <h3>身份与联系</h3>
              <span class="section-hint">须与单位通讯录一致</span>
            </div>
            <div class="field-grid">
              <label class="field">
                <span>登录账号 <i>*</i></span>
                <el-input v-model="form.username" autocomplete="username" placeholder="字母开头，4-32 位" />
              </label>
              <label class="field">
                <span>真实姓名 <i>*</i></span>
                <el-input v-model="form.realName" autocomplete="name" placeholder="用于实名核验" />
              </label>
              <label class="field">
                <span>手机号 <i>*</i></span>
                <el-input v-model="form.phone" maxlength="11" autocomplete="tel" placeholder="11 位手机号" />
              </label>
              <label class="field">
                <span>工作邮箱</span>
                <el-input v-model="form.email" autocomplete="email" placeholder="选填，用于接收通知" />
              </label>
            </div>
          </section>

          <section class="form-section">
            <div class="section-head">
              <span class="section-no mono">02</span>
              <h3>组织归属</h3>
              <span class="section-hint">管理员审批时核定</span>
            </div>
            <div class="field-grid">
              <label class="field field--wide">
                <span>所属电网单位 / 集体 <i>*</i></span>
                <el-input v-model="form.orgName" placeholder="如：南京工程学院后勤管理处" />
              </label>
              <label class="field">
                <span>部门 / 班组</span>
                <el-input v-model="form.department" placeholder="如：配电运维中心" />
              </label>
              <label class="field">
                <span>工号 / 员工编号 <i>*</i></span>
                <el-input v-model="form.employeeNo" placeholder="管理员据此核验身份" />
              </label>
            </div>
          </section>

          <section class="form-section">
            <div class="section-head">
              <span class="section-no mono">03</span>
              <h3>岗位意向</h3>
              <span class="section-hint">最终岗位由管理员核定</span>
            </div>
            <div class="post-list">
              <label class="post" :class="{ 'is-active': form.requestedRole === 'INSPECTOR' }">
                <input v-model="form.requestedRole" type="radio" value="INSPECTOR" />
                <span class="post__mark mono">A</span>
                <span class="post__body"><b>巡检员</b><em>巡检执行 · 缺陷上报 · 工单处置</em></span>
              </label>
              <label class="post" :class="{ 'is-active': form.requestedRole === 'REPAIRER' }">
                <input v-model="form.requestedRole" type="radio" value="REPAIRER" />
                <span class="post__mark mono">B</span>
                <span class="post__body"><b>维修员</b><em>工单接单 · 检修处置 · 结果回填</em></span>
              </label>
            </div>
          </section>

          <section class="form-section">
            <div class="section-head">
              <span class="section-no mono">04</span>
              <h3>账号口令</h3>
              <span class="section-hint">至少 12 个字符，不含弱口令</span>
            </div>
            <div class="field-grid">
              <label class="field">
                <span>设置密码 <i>*</i></span>
                <el-input v-model="form.password" type="password" autocomplete="new-password" show-password placeholder="至少 12 个字符" />
                <span v-if="form.password" class="pwd-meter">
                  <i v-for="n in 4" :key="n" :class="{ 'is-on': strength >= n }"></i>
                  <em :class="`is-${strength}`">{{ strengthText }}</em>
                </span>
              </label>
              <label class="field">
                <span>确认密码 <i>*</i></span>
                <el-input v-model="form.confirmPassword" type="password" autocomplete="new-password" show-password placeholder="再次输入密码" />
              </label>
            </div>
          </section>

          <section class="form-section form-section--verify">
            <div class="section-head">
              <span class="section-no mono">05</span>
              <h3>提交校验</h3>
            </div>
            <div class="verify-row">
              <div class="captcha">
                <span class="captcha__q mono">{{ captchaError ? '验证码获取失败' : (captcha?.question || '加载中…') }}</span>
                <el-input v-model="form.captchaAnswer" placeholder="答案" style="width:120px" @keydown.enter="submit" />
                <el-button link @click="loadCaptcha">{{ captchaError ? '重试' : '换一题' }}</el-button>
              </div>
            </div>
            <el-checkbox v-model="confirmed" class="confirm-line">
              本人承诺所填身份、单位与工号真实有效，岗位或单位变更时将及时报告管理员。
            </el-checkbox>
          </section>

          <div class="form-foot">
            <div class="form-foot__hint">提交后进入待审批队列，审批通过前无法登录。</div>
            <div class="form-foot__actions">
              <el-button @click="backLogin">返回登录</el-button>
              <button class="submit" type="button" :disabled="loading || !confirmed" @click="submit">
                {{ loading ? '正在提交…' : '提交准入申请' }}
                <span>→</span>
              </button>
            </div>
          </div>
        </form>
      </section>
    </main>

    <section v-else class="receipt">
      <div class="receipt__head">
        <div>
          <div class="receipt__kicker mono">APPLICATION RECEIPT / 受理回执</div>
          <h1>实名准入申请已登记</h1>
        </div>
        <span class="receipt__stamp">已受理</span>
      </div>
      <p class="receipt__lede">{{ submitted.message }}</p>
      <dl class="receipt__table">
        <div><dt>申请账号</dt><dd class="mono">{{ submitted.username }}</dd></div>
        <div><dt>当前状态</dt><dd><span class="state-dot">待管理员审批</span></dd></div>
        <div><dt>下一环节</dt><dd>核验所属单位、工号与申请岗位</dd></div>
        <div><dt>安全说明</dt><dd>审批通过前不签发登录令牌，不授予任何业务权限</dd></div>
      </dl>
      <div class="receipt__note">
        管理员完成审批后，请使用本账号与自设密码登录。若信息有误，请联系本单位管理员驳回后重新提交。
      </div>
      <div class="receipt__foot">
        <el-button @click="backLogin">返回登录</el-button>
        <el-button type="primary" @click="submitted = null; loadCaptcha()">修改申请信息</el-button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.intake { min-height: 100%; background: var(--bg-canvas); color: var(--text); }
.intake__bar {
  height: 58px; padding: 0 30px;
  display: flex; align-items: center; gap: 28px;
  background: var(--ink-950); color: #e8e6e1;
  border-bottom: 1px solid rgba(255,255,255,.06);
}
.intake__brand { display: flex; align-items: center; gap: 9px; border: 0; padding: 0; background: transparent; color: #f0efec; cursor: pointer; font-family: inherit; }
.intake__brand svg { width: 22px; height: 22px; }
.intake__brand span { font-size: 13px; font-weight: 600; letter-spacing: .1em; }
.intake__meta { margin-left: auto; display: flex; gap: 24px; font-size: 9px; color: var(--ink-400); letter-spacing: .12em; }
.intake__back { color: var(--ink-300) !important; font-size: 11px !important; }

.sheet {
  max-width: 1120px; margin: 28px auto; background: var(--bg-surface);
  border: 1px solid var(--border); display: grid; grid-template-columns: 296px minmax(0, 1fr);
  box-shadow: 0 14px 40px rgba(23,22,19,.07);
}
.sheet__rail { background: var(--ink-950); color: #e8e6e1; padding: 30px 28px 24px; display: flex; flex-direction: column; }
.rail__code { font-size: 9px; letter-spacing: .18em; color: #b0621c; }
.rail__title { margin: 12px 0 14px; font-size: 27px; line-height: 1.35; font-weight: 600; letter-spacing: .01em; color: #f4f3f0; }
.rail__desc { margin: 0 0 30px; font-size: 11.5px; line-height: 1.9; color: var(--ink-300); }
.route { list-style: none; margin: 0; padding: 0; }
.route__item { display: flex; gap: 12px; position: relative; padding-bottom: 22px; }
.route__item::before { content: ''; position: absolute; left: 9px; top: 22px; bottom: 0; width: 1px; background: rgba(176,181,187,.18); }
.route__item:last-child::before { display: none; }
.route__no { flex: 0 0 auto; width: 19px; height: 19px; line-height: 18px; text-align: center; border: 1px solid var(--ink-600); font-size: 8px; color: var(--ink-400); }
.route__item.is-current .route__no { border-color: #b0621c; color: #d08a45; }
.route__item b { display: block; font-size: 12px; font-weight: 500; color: #dcdad5; }
.route__item p { margin: 3px 0 0; font-size: 10px; line-height: 1.6; color: var(--ink-400); }
.rail__note { margin-top: 12px; padding-top: 16px; border-top: 1px solid rgba(176,181,187,.12); }
.rail__note span { font-size: 8px; letter-spacing: .14em; color: var(--ink-600); }
.rail__note p { margin: 6px 0 0; font-size: 9.5px; line-height: 1.8; color: var(--ink-400); }
.rail__sign { margin-top: auto; padding-top: 26px; font-size: 8px; letter-spacing: .12em; color: var(--ink-600); }

.sheet__body { padding: 30px 36px 26px; min-width: 0; }
.form-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 20px; padding-bottom: 18px; border-bottom: 1px solid var(--border); }
.form-head__kicker { font-size: 9px; letter-spacing: .14em; color: var(--text-subtle); }
.form-head h2 { margin: 6px 0 0; font-size: 20px; font-weight: 600; color: var(--text-strong); }
.form-head__state { font-size: 9px; color: var(--text-subtle); padding: 4px 8px; border: 1px solid var(--border); }
.draft-note { display: flex; align-items: center; gap: 10px; padding: 8px 11px; margin-top: 12px; background: #fdf8f2; border-left: 2px solid #b0621c; }
.draft-note span { font-size: 8px; letter-spacing: .12em; color: #b0621c; }
.draft-note p { margin: 0; flex: 1; font-size: 10px; color: var(--text-muted); }
.draft-note :deep(.el-button) { font-size: 10px; }
.form-section { padding: 20px 0 18px; border-bottom: 1px solid var(--border-soft); }
.section-head { display: flex; align-items: baseline; gap: 9px; margin-bottom: 14px; }
.section-no { font-size: 9px; color: #b0621c; letter-spacing: .08em; }
.section-head h3 { margin: 0; font-size: 13px; font-weight: 600; color: var(--text-strong); }
.section-hint { margin-left: auto; font-size: 10px; color: var(--text-subtle); }
.field-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 13px 18px; }
.field { display: block; min-width: 0; }
.field--wide { grid-column: 1 / -1; }
.field > span:first-child { display: block; font-size: 10.5px; color: var(--text-muted); margin-bottom: 5px; }
.field i { font-style: normal; color: #b0621c; }
.sheet :deep(.el-input__wrapper) { border-radius: 2px; box-shadow: 0 0 0 1px var(--border) inset; }
.sheet :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 1px var(--accent) inset; }
.sheet :deep(.el-input__inner) { font-size: 12px; }

.pwd-meter { display: flex; align-items: center; gap: 4px; margin-top: 6px; }
.pwd-meter i { flex: 1; height: 2px; background: var(--border); }
.pwd-meter i.is-on { background: #b0621c; }
.pwd-meter em { flex: 0 0 auto; width: 58px; font-style: normal; font-size: 9px; color: var(--text-subtle); text-align: right; }
.pwd-meter em.is-1 { color: var(--danger); }
.pwd-meter em.is-3, .pwd-meter em.is-4 { color: var(--success); }

.post-list { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.post { display: flex; align-items: flex-start; gap: 10px; padding: 11px 12px; border: 1px solid var(--border); cursor: pointer; transition: border-color .15s, background .15s; }
.post input { position: absolute; opacity: 0; pointer-events: none; }
.post.is-active { border-color: #b0621c; background: #fdf8f2; }
.post__mark { flex: 0 0 auto; width: 18px; height: 18px; line-height: 17px; text-align: center; border: 1px solid var(--border-strong); font-size: 8px; color: var(--text-subtle); }
.post.is-active .post__mark { border-color: #b0621c; color: #b0621c; }
.post__body b { display: block; font-size: 12px; font-weight: 500; color: var(--text-strong); }
.post__body em { display: block; margin-top: 3px; font-style: normal; font-size: 9.5px; color: var(--text-subtle); }

.verify-row { display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; }
.captcha { display: flex; align-items: center; gap: 8px; }
.captcha__q { min-width: 112px; height: 32px; line-height: 32px; padding: 0 10px; text-align: center; background: var(--bg-subtle); border: 1px solid var(--border); font-size: 11px; color: var(--text-strong); }
.confirm-line { margin-top: 12px; font-size: 11px; color: var(--text-muted); }
.confirm-line :deep(.el-checkbox__label) { font-size: 11px; line-height: 1.65; }

.form-foot { display: flex; align-items: center; justify-content: space-between; gap: 18px; padding-top: 20px; }
.form-foot__hint { font-size: 10.5px; color: var(--text-subtle); }
.form-foot__actions { display: flex; align-items: center; gap: 10px; }
.submit { height: 38px; padding: 0 16px; background: var(--primary-700); color: #f4f3f0; border: 1px solid var(--primary-700); border-radius: 2px; cursor: pointer; font-family: inherit; font-size: 12px; letter-spacing: .04em; display: inline-flex; align-items: center; gap: 18px; }
.submit:hover { background: var(--primary-800); }
.submit:disabled { opacity: .6; cursor: wait; }
.submit span { font-family: var(--font-mono); color: #d08a45; }

/* ---------- 受理回执 ---------- */
.receipt { max-width: 700px; margin: 64px auto; background: var(--bg-surface); border: 1px solid var(--border); padding: 34px 38px 30px; position: relative; }
.receipt__head { display: flex; align-items: flex-start; justify-content: space-between; gap: 30px; padding-bottom: 22px; border-bottom: 1px solid var(--border); }
.receipt__kicker { font-size: 9px; letter-spacing: .16em; color: var(--text-subtle); }
.receipt h1 { margin: 8px 0 0; font-size: 24px; font-weight: 600; color: var(--text-strong); }
.receipt__stamp { flex: 0 0 auto; margin-top: 4px; padding: 5px 10px; border: 1px solid #b0621c; color: #b0621c; font-size: 10px; letter-spacing: .16em; transform: rotate(-4deg); }
.receipt__lede { margin: 20px 0 18px; font-size: 12px; line-height: 1.8; color: var(--text-muted); }
.receipt__table { margin: 0; padding: 0; border-top: 1px solid var(--border-soft); }
.receipt__table > div { display: grid; grid-template-columns: 112px 1fr; gap: 20px; padding: 10px 0; border-bottom: 1px solid var(--border-soft); font-size: 11.5px; }
.receipt__table dt { color: var(--text-subtle); }
.receipt__table dd { margin: 0; color: var(--text-strong); }
.state-dot { display: inline-flex; align-items: center; gap: 6px; color: var(--warning); }
.state-dot::before { content: ''; width: 6px; height: 6px; border-radius: 50%; background: var(--warning); }
.receipt__note { margin: 20px 0; padding: 12px 14px; background: var(--bg-subtle); border-left: 2px solid var(--border-strong); font-size: 10.5px; line-height: 1.8; color: var(--text-subtle); }
.receipt__foot { display: flex; justify-content: flex-end; gap: 10px; }

@media (max-width: 900px) {
  .intake { padding-bottom: 20px; }
  .intake__bar { padding: 0 18px; gap: 12px; }
  .intake__meta { display: none; }
  .sheet { margin: 0; border-left: none; border-right: none; grid-template-columns: 1fr; }
  .sheet__rail { padding: 22px 22px 18px; }
  .rail__desc { margin-bottom: 16px; }
  .route { display: none; }
  .rail__note, .rail__sign { display: none; }
  .rail__title { font-size: 22px; margin-bottom: 8px; }
  .sheet__body { padding: 22px 20px; }
  .field-grid, .post-list { grid-template-columns: 1fr; }
  .field--wide { grid-column: auto; }
  .form-head__state, .section-hint { display: none; }
  .form-foot { flex-direction: column; align-items: stretch; }
  .form-foot__actions { justify-content: flex-end; }
  .receipt { margin: 18px; padding: 24px 20px; }
}
</style>